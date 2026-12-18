package ru.teamlink.server.mail

import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Letter
import ru.teamlink.shared.dto.TopicAuthor
import java.time.OffsetDateTime
import kotlin.time.toKotlinInstant

data class LetterRecipientRecord(
    val userId: Long,
    val fullName: String,
    val readAt: OffsetDateTime?,
)

data class LetterAttachmentRecord(
    val id: Long,
    val letterId: Long?,
    val uploaderId: Long,
    val fileName: String,
    val size: Long,
) {
    fun toDto(): Attachment = Attachment(
        id = id,
        name = fileName,
        size = size,
    )
}

data class LetterRecord(
    val id: Long,
    val senderId: Long,
    val senderName: String,
    val recipients: List<LetterRecipientRecord>,
    val subject: String,
    val body: String,
    val sentAt: OffsetDateTime,
    val files: List<LetterAttachmentRecord> = emptyList(),
) {
    fun isParticipant(userId: Long): Boolean =
        userId == senderId || recipients.any { it.userId == userId }

    fun isUnreadBy(userId: Long): Boolean =
        recipients.any { it.userId == userId && it.readAt == null }

    fun toDto(viewerId: Long): Letter {
        val isRead = if (viewerId == senderId) {
            true
        } else {
            recipients.firstOrNull { it.userId == viewerId }?.readAt != null
        }
        return Letter(
            id = id,
            sender = TopicAuthor(id = senderId, fullName = senderName),
            recipients = recipients.map { TopicAuthor(id = it.userId, fullName = it.fullName) },
            subject = subject,
            body = body,
            sentAt = sentAt.toInstant().toKotlinInstant(),
            files = files.map { it.toDto() },
            read = isRead,
        )
    }
}

data class NewLetterData(
    val senderId: Long,
    val recipientIds: Set<Long>,
    val subject: String,
    val body: String,
    val fileIds: List<Long>,
    val sentAt: OffsetDateTime,
)

data class OutgoingEmail(
    val to: String,
    val subject: String,
    val body: String,
)
