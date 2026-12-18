package ru.teamlink.server.discussions

import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.projects.ProjectRecord
import ru.teamlink.server.projects.ProjectRepository
import ru.teamlink.shared.model.TopicStatus

/**
 * Общие проверки доступа и состояния проекта/темы для сервисов обсуждений (ТП-03–ТП-07, СТ-04).
 */
class DiscussionGuard(
    private val projectRepository: ProjectRepository,
    private val topicRepository: TopicRepository,
    private val accessPolicy: AccessPolicy,
) {
    fun requireProject(projectId: Long): ProjectRecord =
        projectRepository.findById(projectId) ?: throw NotFoundException("Проект не найден.")

    fun requireMemberAccess(actor: AuthenticatedUser, projectId: Long): ProjectRecord {
        val project = requireProject(projectId)
        val isActiveMember = projectRepository.isActiveMember(projectId, actor.id)
        accessPolicy.requireProjectMember(actor, project.ownerId, isActiveMember)
        return project
    }

    fun requireOwnerAccess(actor: AuthenticatedUser, projectId: Long): ProjectRecord {
        val project = requireProject(projectId)
        accessPolicy.requireProjectOwner(actor, project.ownerId)
        return project
    }

    fun requireNotArchived(project: ProjectRecord) {
        if (project.isArchived) {
            throw BadRequestException("Проект в архиве доступен только для чтения.")
        }
    }

    fun requireTopic(topicId: Long): TopicRecord =
        topicRepository.findById(topicId) ?: throw NotFoundException("Тема не найдена.")

    fun requireOpenTopic(topic: TopicRecord) {
        if (topic.status != TopicStatus.OPEN) {
            throw BadRequestException("Тема закрыта и доступна только для чтения.")
        }
    }

    fun activeMemberIds(project: ProjectRecord, excludeUserId: Long): List<Long> =
        projectRepository.findActiveMembers(project.id)
            .map { it.userId }
            .plus(project.ownerId)
            .filter { it != excludeUserId }
            .distinct()
}
