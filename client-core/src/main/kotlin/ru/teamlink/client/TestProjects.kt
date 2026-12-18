package ru.teamlink.client

import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.dto.projectNameError

// Тестовая учётная запись менеджера из TestApiClient. Состояние живёт до закрытия клиента.
internal class TestProjects : ProjectApi {
    private val projects = mutableListOf(
        ProjectDto(1, 1, "Сайт клиента", "Запуск новой главной страницы и личного кабинета.", false, 6, 4),
        ProjectDto(2, 1, "Мобильное приложение", "Подготовка первой версии для Android.", false, 4, 2),
        ProjectDto(3, 1, "Исследование аудитории", "Интервью с пользователями.", true, 3, 0),
    )

    override suspend fun list() = projects.toList()

    override suspend fun create(request: CreateProjectRequest): ProjectDto {
        validateName(request.name, null)
        val id = projects.maxOf { it.id } + 1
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
