package ru.teamlink.client

import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.dto.projectNameError
import kotlin.time.Clock
import kotlin.time.Instant

// Тестовая учётная запись менеджера из TestApiClient. Состояние живёт до закрытия клиента.
internal class TestProjects : ProjectApi {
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

    override suspend fun members(projectId: Long) =
        teams[projectId] ?: throw ProjectFailure("Проект не найден.")

    override suspend fun create(request: CreateProjectRequest): ProjectDto {
        validateName(request.name, null)
        val id = projects.maxOf { it.id } + 1
        teams[id] = listOf(people.first().copy(joinedAt = Clock.System.now()))
        return ProjectDto(id, 1, request.name.trim(), request.description, false, 1, 0).also { projects.add(it) }
    }

    private fun validateName(name: String, id: Long?) {
        projectNameError(name, projects, id)?.let { throw ProjectFailure(it) }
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
        validateName(name, id)
        return old.copy(
            name = name,
            description = request.description ?: old.description,
            isArchived = request.isArchived ?: old.isArchived,
        ).also { projects[projects.indexOf(old)] = it }
    }
}
