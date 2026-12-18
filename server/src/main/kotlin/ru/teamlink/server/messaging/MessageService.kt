package ru.teamlink.server.messaging

import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.UserRecord
import ru.teamlink.server.auth.UserRepository
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.notifications.NoOpNotificationDispatcher
import ru.teamlink.server.notifications.NotificationDispatcher
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ReadMessages
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.model.NotificationType
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * Бизнес-логика личного чата: курсорная история, отметка прочтения, идемпотентная отправка (СТ-09) и live-уведомления.
 */
class MessageService(
    private val messageRepository: MessageRepository,
    private val userRepository: UserRepository,
    private val realtimePublisher: RealtimePublisher,
    private val clock: Clock = Clock.systemUTC(),
    private val notificationDispatcher: NotificationDispatcher = NoOpNotificationDispatcher,
) {
    fun getDialog(
        actor: AuthenticatedUser,
        peerId: Long,
        limit: Int = DEFAULT_LIMIT,
        beforeId: Long? = null,
    ): List<Message> {
        validateLimit(limit)
        val peer = requireActivePeer(actor, peerId)
        val dialog = messageRepository.findDialog(
            userId = actor.id,
            peerId = peer.id,
            limit = limit,
            beforeId = beforeId,
        )
        return dialog.map { it.toDto() }
    }

    suspend fun markRead(actor: AuthenticatedUser, request: ReadMessages) {
        if (request.through <= 0L) {
            throw BadRequestException("Поле through должно быть положительным числом.")
        }
        val peer = requireActivePeer(actor, request.with)
        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        val markedCount = messageRepository.markIncomingAsRead(
            recipientId = actor.id,
            senderId = peer.id,
            throughId = request.through,
            readAt = now,
        )
        if (markedCount > 0) {
            realtimePublisher.notifyUser(
                userId = peer.id,
                event = RealtimeEvent(type = RealtimeEvent.MESSAGE_READ, peerId = actor.id),
            )
            realtimePublisher.notifyUser(
                userId = actor.id,
                event = RealtimeEvent(type = RealtimeEvent.MESSAGE_READ, peerId = peer.id),
            )
        }
    }

    suspend fun sendMessage(actor: AuthenticatedUser, request: OutgoingMessage): SentMessage {
        val recipient = requireActivePeer(actor, request.recipientId)
        val body = validateBody(request.body)
        val clientId = parseClientId(request.clientId)
        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)

        val saved = messageRepository.saveIdempotent(
            NewDirectMessageData(
                senderId = actor.id,
                recipientId = recipient.id,
                clientId = clientId,
                body = body,
                sentAt = now,
            ),
        )
        if (!saved.created && saved.record.recipientId != recipient.id) {
            throw ConflictException("Идентификатор client_id уже использован для другого диалога.")
        }

        if (saved.created) {
            val senderName = userRepository.findById(actor.id)?.fullName ?: actor.email
            notificationDispatcher.dispatch(
                recipientIds = listOf(recipient.id),
                type = NotificationType.MESSAGE_RECEIVED,
                text = "Новое сообщение от $senderName",
                target = Destination(ResultKind.MESSAGE, saved.record.id, peerId = actor.id),
            )
            publishNewMessage(actor.id, recipient.id, saved.record.id)
        }
        return SentMessage(message = saved.record.toDto(), created = saved.created)
    }

    private suspend fun publishNewMessage(senderId: Long, recipientId: Long, messageId: Long) {
        realtimePublisher.notifyUser(
            userId = recipientId,
            event = RealtimeEvent(
                type = RealtimeEvent.MESSAGE_NEW,
                messageId = messageId,
                peerId = senderId,
            ),
        )
        realtimePublisher.notifyUser(
            userId = senderId,
            event = RealtimeEvent(
                type = RealtimeEvent.MESSAGE_NEW,
                messageId = messageId,
                peerId = recipientId,
            ),
        )
    }

    private fun requireActivePeer(actor: AuthenticatedUser, peerId: Long): UserRecord {
        if (peerId == actor.id) {
            throw BadRequestException("Нельзя вести диалог с самим собой.")
        }
        val peer = userRepository.findById(peerId) ?: peerNotFound()
        if (!peer.isActive) {
            throw ForbiddenException("Собеседник недоступен.")
        }
        return peer
    }

    private fun validateLimit(limit: Int) {
        if (limit !in 1..MAX_LIMIT) {
            throw BadRequestException("Параметр limit должен быть от 1 до $MAX_LIMIT.")
        }
    }

    private fun validateBody(rawBody: String): String {
        val body = rawBody.trim()
        if (body.isEmpty()) {
            throw BadRequestException("Текст сообщения не может быть пустым.")
        }
        if (body.length > MAX_BODY_LENGTH) {
            throw BadRequestException("Сообщение не должно превышать $MAX_BODY_LENGTH символов.")
        }
        return body
    }

    private fun parseClientId(rawClientId: String): UUID =
        runCatching { UUID.fromString(rawClientId.trim()) }
            .getOrElse { throw BadRequestException("Поле client_id должно быть корректным UUID.") }

    private fun peerNotFound(): Nothing = throw NotFoundException("Собеседник не найден.")

    companion object {
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
        const val MAX_BODY_LENGTH = 4_000
    }
}
