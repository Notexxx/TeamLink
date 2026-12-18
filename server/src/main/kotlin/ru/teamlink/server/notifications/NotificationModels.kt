package ru.teamlink.server.notifications

import kotlinx.serialization.Serializable
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.model.NotificationType
import java.time.OffsetDateTime
import kotlin.time.toKotlinInstant

@Serializable
data class NotificationPayload(
    val text: String,
    val target: Destination,
)

data class NotificationRecord(
    val id: Long,
    val userId: Long,
    val type: NotificationType,
    val payload: NotificationPayload,
    val isRead: Boolean,
    val createdAt: OffsetDateTime,
) {
    fun toDto(): Notice = Notice(
        id = id,
        type = type,
        text = payload.text,
        time = createdAt.toInstant().toKotlinInstant(),
        target = payload.target,
        read = isRead,
    )
}

data class NewNotificationData(
    val userId: Long,
    val type: NotificationType,
    val payload: NotificationPayload,
    val createdAt: OffsetDateTime,
)
