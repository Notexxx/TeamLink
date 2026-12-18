package ru.teamlink.server.projects

import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.UserRepository
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.notifications.NoOpNotificationDispatcher
import ru.teamlink.server.notifications.NotificationDispatcher
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.DUPLICATE_PROJECT
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.PROJECT_NAME_LIMIT
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role

/**
 * Бизнес-логика управления проектами и составом участников (ТП-01, ТП-02, СТ-04).
 */
class ProjectService(
    private val projectRepository: ProjectRepository,
    private val userRepository: UserRepository,
    private val accessPolicy: AccessPolicy,
    private val notificationDispatcher: NotificationDispatcher = NoOpNotificationDispatcher,
    private val unreadCommentCounts: (Long, List<Long>) -> Map<Long, Int> = { _, _ -> emptyMap() },
) {
    /**
     * Возвращает список проектов, доступных текущему пользователю (`GET /api/v1/projects`, `?scope=all`).
     */
    fun listProjects(actor: AuthenticatedUser, scopeAll: Boolean = false): List<ProjectDto> {
        val projects = if (scopeAll) {
            accessPolicy.requireAdmin(actor)
            projectRepository.findAll()
        } else if (actor.role == Role.ADMIN) {
            projectRepository.findAll()
        } else {
            projectRepository.findByUser(actor.id)
        }
        val unreadByProject = unreadCommentCounts(actor.id, projects.map { it.id })
        return projects.map { project ->
            project.toProjectDto(unreadCommentCount = unreadByProject[project.id] ?: 0)
        }
    }

    /**
     * Создаёт новый проект (`POST /api/v1/projects`, ВИ-1).
     */
    fun createProject(actor: AuthenticatedUser, request: CreateProjectRequest): ProjectDto {
        accessPolicy.requireManagerOrAdmin(actor)

        val name = validateProjectName(ownerId = actor.id, rawName = request.name)
        val description = request.description.trim()

        return projectRepository.create(NewProjectData(name, description, actor.id)).toProjectDto(0)
    }

    /**
     * Редактирует проект, переносит в архив или восстанавливает из архива (`PATCH /api/v1/projects/{id}`).
     */
    fun updateProject(actor: AuthenticatedUser, projectId: Long, request: UpdateProjectRequest): ProjectDto {
        val project = requireProject(projectId)

        accessPolicy.requireProjectOwner(actor, project.ownerId)
        if (project.isArchived && !isUnarchiveOnly(request)) {
            throw BadRequestException("Проект в архиве доступен только для чтения.")
        }

        val validatedName = request.name?.let { validateProjectName(project.ownerId, it, excludeProjectId = projectId) }
        val description = request.description?.trim()
        val updated = projectRepository.update(
            id = projectId,
            data = UpdateProjectData(
                name = validatedName,
                description = description,
                isArchived = request.isArchived,
            ),
        ) ?: throw NotFoundException("Проект не найден.")

        return updated.toProjectDto()
    }

    /**
     * Передаёт владение проектом другому активному менеджеру/администратору (`PATCH /api/v1/projects/{id}`).
     */
    suspend fun transferProject(actor: AuthenticatedUser, projectId: Long, newOwnerId: Long): ProjectDto {
        accessPolicy.requireAdmin(actor)
        val project = requireProject(projectId)
        validateTransferTarget(project, newOwnerId)

        val transferred = projectRepository.update(
            id = projectId,
            data = UpdateProjectData(ownerId = newOwnerId),
        ) ?: throw NotFoundException("Проект не найден.")

        if (newOwnerId != actor.id) {
            notificationDispatcher.dispatch(
                recipientIds = listOf(newOwnerId),
                type = NotificationType.PROJECT_ASSIGNED,
                text = "Вам передан проект «${transferred.name}»",
                target = Destination(ResultKind.PROJECT, transferred.id, projectId = transferred.id),
            )
        }
        return transferred.toProjectDto()
    }

    /**
     * Возвращает список активных участников проекта (`GET /api/v1/projects/{id}/members`).
     */
    fun listMembers(actor: AuthenticatedUser, projectId: Long): List<ProjectMemberDto> {
        val project = requireProject(projectId)
        val isMember = projectRepository.isActiveMember(projectId, actor.id)

        accessPolicy.requireProjectMember(actor, project.ownerId, isMember)

        return projectRepository.findActiveMembers(projectId).map { it.toProjectMemberDto() }
    }

    /**
     * Добавляет сотрудника в проект или повторно активирует исключённого
     * (`POST /api/v1/projects/{id}/members/{user_id}`, ВИ-2).
     */
    suspend fun addMember(actor: AuthenticatedUser, projectId: Long, targetUserId: Long): ProjectMemberDto {
        val project = requireProject(projectId)

        accessPolicy.requireProjectOwner(actor, project.ownerId)
        requireNotArchived(project)

        val targetUser = userRepository.findById(targetUserId) ?: throw NotFoundException("Пользователь не найден.")
        if (!targetUser.isActive) {
            throw BadRequestException("Нельзя добавить деактивированного пользователя в проект.")
        }
        val alreadyActive = projectRepository.isActiveMember(projectId, targetUserId)
        val added = projectRepository.addMember(projectId, targetUserId)
        if (!alreadyActive && targetUserId != actor.id) {
            notificationDispatcher.dispatch(
                recipientIds = listOf(targetUserId),
                type = NotificationType.PROJECT_ASSIGNED,
                text = "Вас добавили в проект «${project.name}»",
                target = Destination(ResultKind.PROJECT, project.id, projectId = project.id),
            )
        }
        return added.toProjectMemberDto()
    }

    /**
     * Исключает участника из проекта мягким удалением `is_active = false`
     * (`DELETE /api/v1/projects/{id}/members/{user_id}`, ВИ-2).
     */
    fun removeMember(actor: AuthenticatedUser, projectId: Long, targetUserId: Long) {
        val project = requireProject(projectId)

        accessPolicy.requireProjectOwner(actor, project.ownerId)
        requireNotArchived(project)

        if (targetUserId == project.ownerId) {
            throw BadRequestException("Нельзя исключить владельца проекта.")
        }

        val removed = projectRepository.removeMember(project.id, targetUserId)
        if (!removed) {
            throw NotFoundException("Участник не найден в проекте.")
        }
    }

    private fun requireProject(projectId: Long): ProjectRecord =
        projectRepository.findById(projectId) ?: throw NotFoundException("Проект не найден.")

    private fun validateTransferTarget(project: ProjectRecord, newOwnerId: Long) {
        if (project.ownerId == newOwnerId) {
            throw ConflictException("Выберите другого менеджера.")
        }
        val newOwner = userRepository.findById(newOwnerId) ?: throw NotFoundException("Пользователь не найден.")
        ensureEligibleOwner(
            isActive = newOwner.isActive,
            canManage = accessPolicy.canUseManagerClient(newOwner.role),
            hasDuplicate = projectRepository.existsByOwnerAndNameIgnoreCase(
                ownerId = newOwnerId,
                name = project.name,
                excludeProjectId = project.id,
            ),
        )
    }

    private fun validateProjectName(ownerId: Long, rawName: String, excludeProjectId: Long? = null): String {
        val name = rawName.trim()
        if (name.isEmpty() || name.length > PROJECT_NAME_LIMIT) {
            throw BadRequestException("Название проекта должно содержать от 1 до $PROJECT_NAME_LIMIT символов.")
        }
        if (projectRepository.existsByOwnerAndNameIgnoreCase(ownerId, name, excludeProjectId)) {
            throw ConflictException(DUPLICATE_PROJECT)
        }
        return name
    }
}

private fun requireNotArchived(project: ProjectRecord) {
    if (project.isArchived) {
        throw BadRequestException("Проект в архиве доступен только для чтения.")
    }
}

private fun ensureEligibleOwner(isActive: Boolean, canManage: Boolean, hasDuplicate: Boolean) {
    if (!isActive || !canManage) {
        throw ConflictException("Новый владелец должен быть активным менеджером или администратором.")
    }
    if (hasDuplicate) {
        throw ConflictException(DUPLICATE_PROJECT)
    }
}

private fun isUnarchiveOnly(request: UpdateProjectRequest): Boolean =
    request.isArchived == false && request.name == null && request.description == null
