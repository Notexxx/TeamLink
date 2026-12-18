package ru.teamlink.client

import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.TopicStatus
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

internal class TestTopics(private val projects: TestProjects, private val feed: TestNotices) {
    private val categories = listOf(
        TopicCategory(1, "Задача", "#2456A6"),
        TopicCategory(2, "Ошибка в системе", "#C0392B"),
        TopicCategory(3, "Вопрос", "#166B60"),
        TopicCategory(4, "Прочее"),
    )
    private val byProject = mutableMapOf<Long, MutableList<Topic>>()
    private val custom = mutableMapOf<Long, TopicCategory>()
    private var nextCategory = categories.maxOf { it.id } + 1
    private var nextId = 1L
    private val manager = TopicAuthor(1, "Менеджер")
    private val replies = TestComments()

    fun forUser(user: CurrentUser, valid: () -> Boolean): TopicApi = object : TopicApi {
        override val comments = replies.forUser(user, ::accessTopic) { topicId, commentId ->
            touch(topicId)
            val topic = accessTopic(topicId, false)
            announce(topic, NotificationType.COMMENT_ADDED, commentId)
        }

        private suspend fun announce(topic: Topic, type: NotificationType, comment: Long? = null) {
            val project = projectForTopic(topic.id)
            val kind = if (comment == null) ResultKind.TOPIC else ResultKind.COMMENT
            val target = Destination(kind, comment ?: topic.id, project, topic.id)
            val label = when (type) {
                NotificationType.TOPIC_CREATED -> "Новая тема"
                NotificationType.COMMENT_ADDED -> "Комментарий"
                else -> "Тема обновлена"
            }
            projects.members(project).filter { it.userId != user.id }.forEach {
                feed.emit(it.userId, type, "$label · ${topic.title}", target)
            }
        }

        private suspend fun accessTopic(topicId: Long, write: Boolean): Topic {
            val id = projectForTopic(topicId)
            checkAccess(id)
            if (write && project(id).isArchived) throw ProjectFailure("Проект в архиве.")
            return byProject.getValue(id).single { it.id == topicId }
        }

        private suspend fun checkAccess(id: Long) {
            if (!valid()) throw ProjectFailure("Войдите заново.", expired = true)
            if (projects.members(id).none { it.userId == user.id }) throw ProjectFailure("Проект недоступен.")
        }

        override suspend fun categories(projectId: Long): List<TopicCategory> {
            checkAccess(projectId)
            return this@TestTopics.categories(projectId)
        }

        override suspend fun category(projectId: Long, id: Long?, change: CategoryChange): TopicCategory {
            checkAccess(projectId)
            val project = project(projectId)
            val own = id == null || custom[id]?.projectId == projectId
            if (project.ownerId != user.id || project.isArchived || !own) {
                throw ProjectFailure("Изменение категории недоступно.")
            }
            change.error(categories(projectId), id)?.let { throw ProjectFailure(it) }
            val row = TopicCategory(id ?: nextCategory++, change.name.trim(), change.color, projectId)
            custom[row.id] = row
            return row
        }

        override suspend fun list(projectId: Long): List<Topic> {
            checkAccess(projectId)
            return rows(project(projectId)).toList()
        }

        override suspend fun create(projectId: Long, draft: TopicDraft): Topic {
            checkAccess(projectId)
            return this@TestTopics.create(projectId, draft, TopicAuthor(user.id, user.fullName))
                .also { announce(it, NotificationType.TOPIC_CREATED) }
        }

        override suspend fun update(topicId: Long, change: TopicChange): Topic {
            val id = projectForTopic(topicId)
            checkAccess(id)
            if (project(id).ownerId != user.id) throw ProjectFailure("Изменить тему может только владелец проекта.")
            return this@TestTopics.update(topicId, change).also { announce(it, NotificationType.TOPIC_UPDATED) }
        }
    }

    private fun touch(topicId: Long) {
        val rows = byProject.getValue(projectForTopic(topicId))
        val index = rows.indexOfFirst { it.id == topicId }
        rows[index] = rows[index].copy(lastActivityAt = Clock.System.now())
    }

    private fun projectForTopic(topicId: Long) =
        byProject.entries.find { entry -> entry.value.any { it.id == topicId } }?.key
            ?: throw ProjectFailure("Тема не найдена.")

    private suspend fun categories(projectId: Long): List<TopicCategory> {
        project(projectId)
        return categories + custom.values.filter { it.projectId == projectId }
    }

    fun unread(user: Long, project: ProjectDto, includeSeeded: Boolean) =
        replies.unread(user, rows(project), includeSeeded)

    private suspend fun create(projectId: Long, draft: TopicDraft, author: TopicAuthor): Topic {
        val project = project(projectId)
        validate(project, draft)
        val rows = rows(project)
        val created = Topic(
            nextId++,
            draft.categoryId,
            draft.title.trim(),
            draft.body,
            author,
            TopicStatus.OPEN,
            Clock.System.now(),
        )
        rows.add(created)
        recount(projectId, rows)
        return created
    }

    private suspend fun update(topicId: Long, change: TopicChange): Topic {
        val projectId = projectForTopic(topicId)
        val rows = byProject.getValue(projectId)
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
        val missing = categories.none { it.id == draft.categoryId } && custom[draft.categoryId]?.projectId != project.id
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
            ).also { if (index == 1) replies.seed(it, manager, executorComments[project.id] ?: 0) }
        }
    }
}

internal val executorComments = mapOf(1L to 3, 2L to 1, 3L to 0)
