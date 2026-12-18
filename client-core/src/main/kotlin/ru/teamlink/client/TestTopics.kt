package ru.teamlink.client

import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.TopicStatus
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

internal class TestTopics(private val projects: TestProjects) : TopicApi {
    private val categories = listOf(
        TopicCategory(1, "Задача", "#2456A6"),
        TopicCategory(2, "Ошибка в системе", "#C0392B"),
        TopicCategory(3, "Вопрос", "#166B60"),
        TopicCategory(4, "Прочее"),
    )
    private val byProject = mutableMapOf<Long, MutableList<Topic>>()
    private var nextId = 1L
    private val manager = TopicAuthor(1, "Менеджер")

    override suspend fun categories(projectId: Long): List<TopicCategory> {
        project(projectId)
        return categories
    }

    override suspend fun list(projectId: Long) = rows(project(projectId)).toList()

    override suspend fun create(projectId: Long, draft: TopicDraft): Topic {
        val project = project(projectId)
        validate(project, draft)
        val rows = rows(project)
        val created = Topic(
            nextId++,
            draft.categoryId,
            draft.title.trim(),
            draft.body,
            manager,
            TopicStatus.OPEN,
            Clock.System.now(),
        )
        rows.add(created)
        recount(projectId, rows)
        return created
    }

    override suspend fun update(topicId: Long, change: TopicChange): Topic {
        val (projectId, rows) = byProject.entries.find { entry -> entry.value.any { it.id == topicId } }
            ?: throw ProjectFailure("Тема не найдена.")
        val index = rows.indexOfFirst { it.id == topicId }
        val old = rows[index]
        val edited = old.copy(
            title = change.title?.trim() ?: old.title,
            categoryId = change.categoryId ?: old.categoryId,
            body = change.body ?: old.body,
            status = change.status ?: old.status,
            lastActivityAt = Clock.System.now(),
        )
        validate(project(projectId), TopicDraft(edited.title, edited.body, edited.categoryId))
        rows[index] = edited
        recount(projectId, rows)
        return edited
    }

    private suspend fun project(id: Long) =
        projects.list().find { it.id == id } ?: throw ProjectFailure("Проект не найден.")

    private fun validate(project: ProjectDto, draft: TopicDraft) {
        if (project.isArchived) throw ProjectFailure("Проект в архиве доступен только для чтения.")
        val missing = categories.none { it.id == draft.categoryId }
        val error = draft.titleError() ?: "Выберите категорию.".takeIf { missing }
        if (error != null) throw ProjectFailure(error)
    }

    private fun recount(id: Long, rows: List<Topic>) {
        projects.updateOpenCount(id, rows.count { it.status == TopicStatus.OPEN })
    }

    private fun rows(project: ProjectDto) = byProject.getOrPut(project.id) {
        val titles = listOf("Подготовить макет", "Не работает поиск", "Когда покажем прототип?", "План встречи")
        MutableList(project.openTopicCount) { index ->
            Topic(
                nextId++,
                categories[index].id,
                titles[index],
                "Проект «${project.name}»",
                if (index == 1) TopicAuthor(2, "Исполнитель") else manager,
                TopicStatus.OPEN,
                Clock.System.now() - index.minutes,
            )
        }
    }
}
