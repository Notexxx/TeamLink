package ru.teamlink.server.files

import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.discussions.AttachmentRecord
import ru.teamlink.server.mail.LetterAttachmentRecord
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong

class InMemoryFileRepository(
    private val clock: Clock = Clock.systemUTC(),
) : FileRepository {
    private val sequence = AtomicLong(0L)
    private val attachments = LinkedHashMap<Long, StoredAttachmentRecord>()
    private val commentProjects = mutableMapOf<Long, Long>()
    private val letterAccess = mutableMapOf<Long, LetterAccess>()

    override fun create(data: NewAttachmentData): StoredAttachmentRecord {
        val id = sequence.incrementAndGet()
        val record = StoredAttachmentRecord(
            id = id,
            commentId = null,
            letterId = null,
            uploaderId = data.uploaderId,
            fileName = data.fileName,
            size = data.size,
            mimeType = data.mimeType,
            storagePath = data.storagePath,
            createdAt = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC),
        )
        attachments[id] = record
        return record
    }

    override fun findAccessContext(fileId: Long, userId: Long): AttachmentAccessContext? {
        val attachment = attachments[fileId] ?: return null
        val projectId = attachment.commentId?.let { commentProjects[it] }
        val letter = attachment.letterId?.let { letterAccess[it] }
        return AttachmentAccessContext(
            attachment = attachment,
            projectId = projectId,
            letterSenderId = letter?.senderId,
            isLetterRecipient = letter != null && userId in letter.recipientIds,
        )
    }

    fun findById(fileId: Long): StoredAttachmentRecord? = attachments[fileId]

    fun findByComment(commentId: Long): List<AttachmentRecord> =
        attachments.values
            .filter { it.commentId == commentId }
            .sortedBy { it.id }
            .map { it.toDiscussionAttachmentRecord() }

    fun findByLetter(letterId: Long): List<LetterAttachmentRecord> =
        attachments.values
            .filter { it.letterId == letterId }
            .sortedBy { it.id }
            .map { it.toLetterAttachmentRecord() }

    fun attachToComment(fileIds: List<Long>, authorId: Long, commentId: Long, projectId: Long) {
        val rows = fileIds.mapNotNull { attachments[it] }
        val allValid = rows.size == fileIds.size && rows.all { row ->
            row.uploaderId == authorId && row.commentId == null && row.letterId == null
        }
        if (!allValid) {
            throw BadRequestException("Некоторые вложения недоступны или уже привязаны.")
        }
        commentProjects[commentId] = projectId
        fileIds.forEach { fileId ->
            val current = checkNotNull(attachments[fileId])
            attachments[fileId] = current.copy(commentId = commentId)
        }
    }

    fun attachToLetter(fileId: Long, letterId: Long, senderId: Long, recipientIds: Set<Long>) {
        val current = checkNotNull(attachments[fileId]) { "Attachment $fileId not found" }
        attachments[fileId] = current.copy(letterId = letterId)
        letterAccess[letterId] = LetterAccess(senderId = senderId, recipientIds = recipientIds)
    }

    fun attachToLetter(fileIds: List<Long>, senderId: Long, letterId: Long, recipientIds: Set<Long>) {
        if (fileIds.isEmpty()) return
        val rows = fileIds.mapNotNull { attachments[it] }
        val allOwned = rows.size == fileIds.size && rows.all { it.uploaderId == senderId }
        if (!allOwned) {
            throw BadRequestException("Некоторые вложения не найдены или недоступны.")
        }
        val allUnbound = rows.all { it.commentId == null && it.letterId == null }
        if (!allUnbound) {
            throw ConflictException("Некоторые вложения уже привязаны к другому комментарию или письму.")
        }
        letterAccess[letterId] = LetterAccess(senderId = senderId, recipientIds = recipientIds)
        fileIds.forEach { fileId ->
            val current = checkNotNull(attachments[fileId])
            attachments[fileId] = current.copy(letterId = letterId)
        }
    }

    private fun StoredAttachmentRecord.toDiscussionAttachmentRecord(): AttachmentRecord = AttachmentRecord(
        id = id,
        commentId = commentId,
        letterId = letterId,
        uploaderId = uploaderId,
        fileName = fileName,
        size = size,
    )

    private fun StoredAttachmentRecord.toLetterAttachmentRecord(): LetterAttachmentRecord = LetterAttachmentRecord(
        id = id,
        letterId = letterId,
        uploaderId = uploaderId,
        fileName = fileName,
        size = size,
    )

    private data class LetterAccess(
        val senderId: Long,
        val recipientIds: Set<Long>,
    )
}
