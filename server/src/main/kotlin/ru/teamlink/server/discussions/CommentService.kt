package ru.teamlink.server.discussions

import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.notifications.NoOpNotificationDispatcher
import ru.teamlink.server.notifications.NotificationDispatcher
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.EditComment
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.ReadComments
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.model.NotificationType
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Бизнес-логика комментариев внутри тем обсуждения (ТП-06–ТП-07).
 */
class CommentService(
    private val commentRepository: CommentRepository,
    private val guard: DiscussionGuard,
    private val clock: Clock = Clock.systemUTC(),
    private val notificationDispatcher: NotificationDispatcher = NoOpNotificationDispatcher,
) {
    fun listComments(actor: AuthenticatedUser, topicId: Long): List<Comment> {
        val topic = guard.requireTopic(topicId)
        guard.requireMemberAccess(actor, topic.projectId)
        return commentRepository.findByTopic(topicId).map { it.toDto() }
    }

    fun markRead(actor: AuthenticatedUser, topicId: Long, request: ReadComments) {
        if (request.through <= 0L) {
            throw BadRequestException("Поле through должно быть положительным числом.")
        }
        val topic = guard.requireTopic(topicId)
        guard.requireMemberAccess(actor, topic.projectId)
        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        commentRepository.markRead(topicId, actor.id, request.through, now)
    }

    suspend fun addComment(actor: AuthenticatedUser, topicId: Long, request: AddComment): Comment {
        val topic = guard.requireTopic(topicId)
        val project = guard.requireMemberAccess(actor, topic.projectId)
        guard.requireNotArchived(project)
        guard.requireOpenTopic(topic)

        val body = validateCommentBody(request.body)
        val fileIds = validateFileIds(request.fileIds)

        val created = commentRepository.create(
            NewCommentData(
                topicId = topicId,
                authorId = actor.id,
                body = body,
                fileIds = fileIds,
            ),
        )
        notificationDispatcher.dispatch(
            recipientIds = guard.activeMemberIds(project, excludeUserId = actor.id),
            type = NotificationType.COMMENT_ADDED,
            text = "${created.authorName} прокомментировал тему «${topic.title}»",
            target = Destination(ResultKind.COMMENT, created.id, projectId = project.id, topicId = topic.id),
        )
        return created.toDto()
    }

    fun editComment(actor: AuthenticatedUser, commentId: Long, request: EditComment): Comment {
        val comment = requireComment(commentId)
        val topic = guard.requireTopic(comment.topicId)
        val project = guard.requireMemberAccess(actor, topic.projectId)
        requireCommentAuthor(actor, comment.authorId)
        guard.requireNotArchived(project)
        guard.requireOpenTopic(topic)

        val body = validateCommentBody(request.body)
        val editedAt = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        val updated = commentRepository.update(
            id = commentId,
            data = UpdateCommentData(body = body, editedAt = editedAt),
        ) ?: notFound()
        return updated.toDto()
    }

    private fun requireComment(commentId: Long): CommentRecord =
        commentRepository.findById(commentId) ?: notFound()

    private fun requireCommentAuthor(actor: AuthenticatedUser, authorId: Long) {
        if (actor.id != authorId) {
            throw ForbiddenException("Можно изменять только свои комментарии.")
        }
    }

    private fun validateCommentBody(rawBody: String): String {
        val body = rawBody.trim()
        if (body.isEmpty()) {
            throw BadRequestException("Введите текст комментария.")
        }
        return body
    }

    private fun validateFileIds(fileIds: List<Long>): List<Long> {
        if (fileIds.size > FILE_LIMIT) {
            throw BadRequestException("Можно прикрепить до $FILE_LIMIT файлов.")
        }
        return fileIds.distinct()
    }

    private fun notFound(): Nothing = throw NotFoundException("Комментарий не найден.")
}
