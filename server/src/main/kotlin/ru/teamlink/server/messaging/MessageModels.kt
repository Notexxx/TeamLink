package ru.teamlink.server.messaging

import kotlinx.serialization.Serializable
import ru.teamlink.shared.dto.Message
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.time.toKotlinInstant

data class DirectMessageRecord(
    val id: Long,
    val senderId: Long,
    val recipientId: Long,
    val clientId: UUID,
    val body: String,
    val sentAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
) {
    fun toDto(): Message = Message(
        id = id,
        senderId = senderId,
        recipientId = recipientId,
        body = body,
        sentAt = sentAt.toInstant().toKotlinInstant(),
        read = readAt != null,
    )
}

data class NewDirectMessageData(
    val senderId: Long,
    val recipientId: Long,
    val clientId: UUID,
    val body: String,
    val sentAt: OffsetDateTime,
)

data class SendMessageResult(
    val record: DirectMessageRecord,
    val created: Boolean,
)

data class SentMessage(
    val message: Message,
    val created: Boolean,
)

@Serializable
data class RealtimeEvent(
    val type: String,
    val userId: Long? = null,
    val messageId: Long? = null,
    val letterId: Long? = null,
    val notificationId: Long? = null,
    val peerId: Long? = null,
    val online: Boolean? = null,
) {
    companion object {
        const val MESSAGE_NEW = "message.new"
        const val MESSAGE_READ = "message.read"
        const val MAIL_NEW = "mail.new"
        const val NOTIFICATION_NEW = "notification.new"
        const val PRESENCE = "presence"
    }
}
