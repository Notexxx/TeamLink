package ru.teamlink.server.notifications

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.slf4j.LoggerFactory
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.messaging.RealtimeEvent
import ru.teamlink.server.messaging.RealtimePublisher
import ru.teamlink.server.projects.ProjectRepository
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.MarkNotices
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

interface NotificationDispatcher {
    suspend fun dispatch(
        recipientIds: Collection<Long>,
        type: NotificationType,
        text: String,
        target: Destination,
    )
}

object NoOpNotificationDispatcher : NotificationDispatcher {
    override suspend fun dispatch(
        recipientIds: Collection<Long>,
        type: NotificationType,
        text: String,
        target: Destination,
    ) = Unit
}

/**
 * Центр уведомлений: чтение, отметка прочтения, пакетная запись и live-пуш в WebSocket.
 */
class NotificationService(
    private val notificationRepository: NotificationRepository,
    private val projectRepository: ProjectRepository,
    private val realtimePublisher: RealtimePublisher,
    private val clock: Clock = Clock.systemUTC(),
) : NotificationDispatcher {
    private val logger = LoggerFactory.getLogger(NotificationService::class.java)

    fun listNotifications(actor: AuthenticatedUser): List<Notice> {
        val records = notificationRepository.findByUser(actor.id, MAX_LIST_LIMIT)
        val filtered = if (actor.role == Role.ADMIN) {
            records
        } else {
            val accessibleProjectIds = projectRepository.findByUser(actor.id).map { it.id }.toSet()
            records.filter { record ->
                val projectId = record.payload.target.projectId
                projectId == null || projectId in accessibleProjectIds
            }
        }
        return filtered.map { it.toDto() }
    }

    fun markRead(actor: AuthenticatedUser, request: MarkNotices) {
        if (request.ids.isEmpty() || request.ids.any { it <= 0L }) {
            throw BadRequestException("Укажите корректные идентификаторы уведомлений.")
        }
        notificationRepository.markRead(actor.id, request.ids)
    }

    override suspend fun dispatch(
        recipientIds: Collection<Long>,
        type: NotificationType,
        text: String,
        target: Destination,
    ) {
        val uniqueRecipients = recipientIds.filter { it > 0L }.distinct()
        if (uniqueRecipients.isEmpty()) return

        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        val payload = NotificationPayload(
            text = text.trim().take(MAX_TEXT_LENGTH),
            target = target,
        )
        val items = uniqueRecipients.map { userId ->
            NewNotificationData(
                userId = userId,
                type = type,
                payload = payload,
                createdAt = now,
            )
        }
        val created = notificationRepository.createBatch(items)
        created.forEach { record ->
            val result = runCatching {
                realtimePublisher.notifyUser(
                    userId = record.userId,
                    event = RealtimeEvent(
                        type = RealtimeEvent.NOTIFICATION_NEW,
                        notificationId = record.id,
                    ),
                )
            }
            if (result.isFailure) {
                currentCoroutineContext().ensureActive()
                logger.warn(
                    "Не удалось отправить WS-уведомление id={} пользователю {}: {}",
                    record.id,
                    record.userId,
                    result.exceptionOrNull()?.message,
                )
            }
        }
    }

    companion object {
        const val MAX_LIST_LIMIT = 200
        const val MAX_TEXT_LENGTH = 500
    }
}
