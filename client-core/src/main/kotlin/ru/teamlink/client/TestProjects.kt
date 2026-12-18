package ru.teamlink.client

import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.dto.projectNameError
import ru.teamlink.shared.model.NotificationType
import kotlin.time.Clock
import kotlin.time.Instant

// Тестовая учётная запись менеджера из TestApiClient. Состояние живёт до закрытия клиента.
internal class TestProjects(private val feed: TestNotices, private val contacts: () -> List<Contact>) : ProjectApi {
    private val projects = mutableListOf(
        ProjectDto(1, 1, "Сайт клиента", "Запуск новой главной страницы и личного кабинета.", false, 6, 4),
        ProjectDto(2, 1, "Мобильное приложение", "Подготовка первой версии для Android.", false, 4, 2),
        ProjectDto(3, 1, "Исследование аудитории", "Интервью с пользователями.", true, 3, 0),
    )

    private val people = listOf(
        ProjectMemberDto(1, "Менеджер", "manager@teamlink.test", Instant.parse("2026-11-17T10:00:00Z")),
        ProjectMemberDto(2, "Исполнитель", "executor@teamlink.test", Instant.parse("2026-11-18T10:00:00Z")),
        ProjectMemberDto(4, "Мария Орлова", "orlova@teamlink.test", Instant.parse("2026-11-19T10:00:00Z")),
        ProjectMemberDto(5, "Антон Петров", "petrov@teamlink.test", Instant.parse("2026-11-20T10:00:00Z")),
        ProjectMemberDto(6, "Анна Белова", "belova@teamlink.test", Instant.parse("2026-11-21T10:00:00Z")),
        ProjectMemberDto(7, "Илья Попов", "popov@teamlink.test", Instant.parse("2026-11-22T10:00:00Z")),
    )
    private val teams = projects.associate { it.id to people.take(it.memberCount) }.toMutableMap()

    override suspend fun list() = projects.toList()

    override suspend fun directory() = contacts()

    override suspend fun setMember(projectId: Long, userId: Long, add: Boolean) {
        val project = projects.find { it.id == projectId } ?: throw ProjectFailure("Проект не найден.")
        if (project.isArchived || project.ownerId == userId) throw ProjectFailure("Изменить состав нельзя.")
        val current = members(projectId)
        val next = if (add) {
            val person = contacts().contact(userId)
            val joined = ProjectMemberDto(userId, person.fullName, person.email, Clock.System.now())
            (current + joined).distinctBy { it.userId }
        } else {
            current.filterNot { it.userId == userId }
        }
        teams[projectId] = next
        projects[projects.indexOf(project)] = project.copy(memberCount = next.size)
        if (next.size > current.size) {
            val target = Destination(ResultKind.PROJECT, projectId, projectId)
            feed.emit(userId, NotificationType.PROJECT_ASSIGNED, "Доступ к проекту «${project.name}»", target)
        } else if (!add) {
            feed.revoke(userId, projectId)
        }
    }

    suspend fun transfer(id: Long, ownerId: Long) {
        val current = projects.find { it.id == id } ?: throw AdminFailure("Проект не найден.")
        val owned = projects.filter { it.ownerId == ownerId }
        val issue = when {
            current.ownerId == ownerId -> "Выберите другого менеджера."
            projectNameError(current.name, owned, null) != null -> "У менеджера уже есть проект с таким названием."
            else -> null
        }
        if (issue != null) throw AdminFailure(issue)
        val person = contacts().contact(ownerId)
        val joined = ProjectMemberDto(ownerId, person.fullName, person.email, Clock.System.now())
        val team = (members(id) + joined).distinctBy { it.userId }
        teams[id] = team
        projects[projects.indexOf(current)] = current.copy(ownerId = ownerId, memberCount = team.size)
        val target = Destination(ResultKind.PROJECT, id, id)
        feed.emit(ownerId, NotificationType.PROJECT_ASSIGNED, "Вам передан проект «${current.name}»", target)
    }

    fun ownedBy(id: Long, valid: () -> Boolean): ProjectApi = object : ProjectApi by this {
        private fun verifySession() {
            if (!valid()) throw ProjectFailure("Войдите заново.", expired = true)
        }

        private fun verify(projectId: Long) {
            verifySession()
            if (projects.none { it.id == projectId && it.ownerId == id }) throw ProjectFailure("Нет доступа.")
        }

        override suspend fun list(): List<ProjectDto> {
            verifySession()
            return projects.filter { it.ownerId == id }
        }

        override suspend fun directory(): List<Contact> {
            verifySession()
            return contacts().filter { it.id != id }
        }

        override suspend fun create(request: CreateProjectRequest): ProjectDto {
            verifySession()
            return createFor(id, request)
        }

        override suspend fun members(projectId: Long): List<ProjectMemberDto> {
            verify(projectId)
            return this@TestProjects.members(projectId)
        }

        override suspend fun setMember(projectId: Long, userId: Long, add: Boolean) {
            verify(projectId)
            this@TestProjects.setMember(projectId, userId, add)
        }

        override suspend fun update(id: Long, request: UpdateProjectRequest): ProjectDto {
            verify(id)
            return this@TestProjects.update(id, request)
        }
    }

    override suspend fun members(projectId: Long) =
        teams[projectId] ?: throw ProjectFailure("Проект не найден.")

    override suspend fun create(request: CreateProjectRequest) = createFor(1, request)

    private fun createFor(ownerId: Long, request: CreateProjectRequest): ProjectDto {
        validateName(request.name, ownerId, null)
        val id = projects.maxOf { it.id } + 1
        val user = contacts().contact(ownerId)
        teams[id] = listOf(ProjectMemberDto(ownerId, user.fullName, user.email, Clock.System.now()))
        return ProjectDto(id, ownerId, request.name.trim(), request.description, false, 1, 0).also { projects.add(it) }
    }

    private fun validateName(name: String, ownerId: Long, id: Long?) {
        val owned = projects.filter { it.ownerId == ownerId }
        projectNameError(name, owned, id)?.let { throw ProjectFailure(it) }
    }

    fun updateOpenCount(projectId: Long, count: Int) {
        val index = projects.indexOfFirst { it.id == projectId }
        projects[index] = projects[index].copy(openTopicCount = count)
    }

    override suspend fun update(id: Long, request: UpdateProjectRequest): ProjectDto {
        val old = projects.find { it.id == id } ?: throw ProjectFailure("Проект не найден.")
        if (old.isArchived && request != UpdateProjectRequest(isArchived = false)) {
            throw ProjectFailure("Проект в архиве доступен только для чтения.")
        }
        val name = request.name?.trim() ?: old.name
        validateName(name, old.ownerId, id)
        return old.copy(
            name = name,
            description = request.description ?: old.description,
            isArchived = request.isArchived ?: old.isArchived,
        ).also { projects[projects.indexOf(old)] = it }
    }
}

private fun List<Contact>.contact(id: Long) =
    singleOrNull { it.id == id } ?: throw ProjectFailure("Сотрудник недоступен.")
