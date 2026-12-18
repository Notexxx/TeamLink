package ru.teamlink.server.files

import java.time.OffsetDateTime

data class StoredAttachmentRecord(
    val id: Long,
    val commentId: Long?,
    val letterId: Long?,
    val uploaderId: Long,
    val fileName: String,
    val size: Long,
    val mimeType: String,
    val storagePath: String,
    val createdAt: OffsetDateTime,
)

data class NewAttachmentData(
    val uploaderId: Long,
    val fileName: String,
    val size: Long,
    val mimeType: String,
    val storagePath: String,
)

data class AttachmentAccessContext(
    val attachment: StoredAttachmentRecord,
    val projectId: Long? = null,
    val letterSenderId: Long? = null,
    val isLetterRecipient: Boolean = false,
)

class DownloadedFile(
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val bytes: ByteArray,
)
