package ru.teamlink.server.discussions

import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft

/**
 * Бизнес-логика тем обсуждения внутри проекта (ТП-03–ТП-05).
 */
class TopicService(
    private val topicRepository: TopicRepository,
    private val categoryRepository: CategoryRepository,
    private val guard: DiscussionGuard,
) {
    fun listTopics(
        actor: AuthenticatedUser,
        projectId: Long,
        filter: TopicFilter = TopicFilter(),
    ): List<Topic> {
        guard.requireMemberAccess(actor, projectId)
        return topicRepository.findByProject(projectId, filter).map { it.toDto() }
    }

    fun createTopic(actor: AuthenticatedUser, projectId: Long, request: TopicDraft): Topic {
        val project = guard.requireMemberAccess(actor, projectId)
        guard.requireNotArchived(project)

        val title = validateTopicTitle(request.title)
        requireCategoryForProject(projectId, request.categoryId)

        val created = topicRepository.create(
            NewTopicData(
                projectId = projectId,
                categoryId = request.categoryId,
                authorId = actor.id,
                title = title,
                body = request.body.trim(),
            ),
        )
        return created.toDto()
    }

    fun updateTopic(actor: AuthenticatedUser, topicId: Long, request: TopicChange): Topic {
        val topic = guard.requireTopic(topicId)
        val project = guard.requireOwnerAccess(actor, topic.projectId)
        guard.requireNotArchived(project)

        val validatedTitle = request.title?.let(::validateTopicTitle)
        val trimmedBody = request.body?.trim()
        request.categoryId?.let { requireCategoryForProject(topic.projectId, it) }

        val updated = topicRepository.update(
            id = topicId,
            data = UpdateTopicData(
                title = validatedTitle,
                body = trimmedBody,
                categoryId = request.categoryId,
                status = request.status,
            ),
        ) ?: throw NotFoundException("Тема не найдена.")
        return updated.toDto()
    }

    private fun validateTopicTitle(rawTitle: String): String {
        val title = rawTitle.trim()
        if (title.isEmpty() || title.length > TOPIC_TITLE_LIMIT) {
            throw BadRequestException("Заголовок темы должен содержать от 1 до $TOPIC_TITLE_LIMIT символов.")
        }
        return title
    }

    private fun requireCategoryForProject(projectId: Long, categoryId: Long) {
        val category = categoryRepository.findById(categoryId)
        val belongsToProject = category != null && (category.projectId == null || category.projectId == projectId)
        if (!belongsToProject) {
            throw BadRequestException("Выберите допустимую категорию проекта.")
        }
    }

    private companion object {
        const val TOPIC_TITLE_LIMIT = 300
    }
}
