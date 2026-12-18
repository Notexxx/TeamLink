package ru.teamlink.server.files

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import ru.teamlink.server.db.tables.Attachments
import ru.teamlink.server.db.tables.Comments
import ru.teamlink.server.db.tables.LetterRecipients
import ru.teamlink.server.db.tables.Letters
import ru.teamlink.server.db.tables.Topics

interface FileRepository {
    fun create(data: NewAttachmentData): StoredAttachmentRecord
    fun findAccessContext(fileId: Long, userId: Long): AttachmentAccessContext?
}

class ExposedFileRepository : FileRepository {
    override fun create(data: NewAttachmentData): StoredAttachmentRecord = transaction {
        val id = Attachments.insertAndGetId {
            it[commentId] = null
            it[letterId] = null
            it[uploaderId] = data.uploaderId
            it[fileName] = data.fileName
            it[size] = data.size
            it[mimeType] = data.mimeType
            it[storagePath] = data.storagePath
        }.value

        Attachments.selectAll()
            .where { Attachments.id eq id }
            .single()
            .toStoredAttachmentRecord()
    }

    override fun findAccessContext(fileId: Long, userId: Long): AttachmentAccessContext? = transaction {
        val row = Attachments.selectAll()
            .where { Attachments.id eq fileId }
            .singleOrNull()
            ?: return@transaction null

        val attachment = row.toStoredAttachmentRecord()
        val projectId = attachment.commentId?.let(::findProjectIdByComment)
        val letterSenderId = attachment.letterId?.let(::findLetterSenderId)
        val isRecipient = attachment.letterId?.let { hasLetterRecipient(it, userId) } ?: false

        AttachmentAccessContext(
            attachment = attachment,
            projectId = projectId,
            letterSenderId = letterSenderId,
            isLetterRecipient = isRecipient,
        )
    }
}

private fun findProjectIdByComment(commentId: Long): Long? =
    (Comments innerJoin Topics)
        .select(Topics.projectId)
        .where { Comments.id eq commentId }
        .singleOrNull()
        ?.get(Topics.projectId)
        ?.value

private fun findLetterSenderId(letterId: Long): Long? =
    Letters.select(Letters.senderId)
        .where { Letters.id eq letterId }
        .singleOrNull()
        ?.get(Letters.senderId)
        ?.value

private fun hasLetterRecipient(letterId: Long, userId: Long): Boolean =
    !LetterRecipients.selectAll()
        .where { (LetterRecipients.letterId eq letterId) and (LetterRecipients.userId eq userId) }
        .empty()

private fun ResultRow.toStoredAttachmentRecord(): StoredAttachmentRecord = StoredAttachmentRecord(
    id = this[Attachments.id].value,
    commentId = this[Attachments.commentId]?.value,
    letterId = this[Attachments.letterId]?.value,
    uploaderId = this[Attachments.uploaderId].value,
    fileName = this[Attachments.fileName],
    size = this[Attachments.size],
    mimeType = this[Attachments.mimeType],
    storagePath = this[Attachments.storagePath],
    createdAt = this[Attachments.createdAt],
)
