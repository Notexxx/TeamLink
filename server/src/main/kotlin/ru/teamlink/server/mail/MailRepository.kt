package ru.teamlink.server.mail

import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.db.tables.Attachments
import ru.teamlink.server.db.tables.LetterRecipients
import ru.teamlink.server.db.tables.Letters
import ru.teamlink.server.db.tables.Users
import java.time.OffsetDateTime

interface MailRepository {
    fun findInbox(userId: Long): List<LetterRecord>
    fun findSent(userId: Long): List<LetterRecord>
    fun findById(letterId: Long): LetterRecord?
    fun create(data: NewLetterData): LetterRecord
    fun markAsRead(letterId: Long, userId: Long, readAt: OffsetDateTime): Boolean
}

class ExposedMailRepository : MailRepository {
    override fun findInbox(userId: Long): List<LetterRecord> = transaction {
        val headers = Letters
            .join(LetterRecipients, JoinType.INNER, onColumn = Letters.id, otherColumn = LetterRecipients.letterId)
            .join(Users, JoinType.INNER, onColumn = Letters.senderId, otherColumn = Users.id)
            .select(Letters.id, Letters.senderId, Users.fullName, Letters.subject, Letters.body, Letters.sentAt)
            .where { LetterRecipients.userId eq userId }
            .orderBy(Letters.sentAt to SortOrder.DESC, Letters.id to SortOrder.DESC)
            .map { it.toLetterHeader() }
        hydrateLetters(headers)
    }

    override fun findSent(userId: Long): List<LetterRecord> = transaction {
        val headers = Letters
            .join(Users, JoinType.INNER, onColumn = Letters.senderId, otherColumn = Users.id)
            .select(Letters.id, Letters.senderId, Users.fullName, Letters.subject, Letters.body, Letters.sentAt)
            .where { Letters.senderId eq userId }
            .orderBy(Letters.sentAt to SortOrder.DESC, Letters.id to SortOrder.DESC)
            .map { it.toLetterHeader() }
        hydrateLetters(headers)
    }

    override fun findById(letterId: Long): LetterRecord? = transaction {
        val header = Letters
            .join(Users, JoinType.INNER, onColumn = Letters.senderId, otherColumn = Users.id)
            .select(Letters.id, Letters.senderId, Users.fullName, Letters.subject, Letters.body, Letters.sentAt)
            .where { Letters.id eq letterId }
            .singleOrNull()
            ?.toLetterHeader()
            ?: return@transaction null
        hydrateLetters(listOf(header)).single()
    }

    override fun create(data: NewLetterData): LetterRecord = transaction {
        if (data.fileIds.isNotEmpty()) {
            validateAttachableFiles(data.fileIds, data.senderId)
        }

        val letterId = Letters.insertAndGetId {
            it[senderId] = data.senderId
            it[subject] = data.subject
            it[body] = data.body
            it[sentAt] = data.sentAt
        }.value

        LetterRecipients.batchInsert(data.recipientIds.sorted()) { recipientId ->
            this[LetterRecipients.letterId] = letterId
            this[LetterRecipients.userId] = recipientId
            this[LetterRecipients.readAt] = null
        }

        if (data.fileIds.isNotEmpty()) {
            attachFilesToLetter(letterId, data.senderId, data.fileIds)
        }

        val header = Letters
            .join(Users, JoinType.INNER, onColumn = Letters.senderId, otherColumn = Users.id)
            .select(Letters.id, Letters.senderId, Users.fullName, Letters.subject, Letters.body, Letters.sentAt)
            .where { Letters.id eq letterId }
            .single()
            .toLetterHeader()
        hydrateLetters(listOf(header)).single()
    }

    override fun markAsRead(letterId: Long, userId: Long, readAt: OffsetDateTime): Boolean = transaction {
        val updated = LetterRecipients.update({
            (LetterRecipients.letterId eq letterId) and
                (LetterRecipients.userId eq userId) and
                LetterRecipients.readAt.isNull()
        }) {
            it[LetterRecipients.readAt] = readAt
        }
        updated > 0
    }
}

private data class LetterHeader(
    val id: Long,
    val senderId: Long,
    val senderName: String,
    val subject: String,
    val body: String,
    val sentAt: OffsetDateTime,
)

private fun validateAttachableFiles(fileIds: List<Long>, senderId: Long) {
    val rows = Attachments.selectAll()
        .where { Attachments.id inList fileIds }
        .toList()

    val allOwned = rows.size == fileIds.size && rows.all { it[Attachments.uploaderId].value == senderId }
    if (!allOwned) {
        throw BadRequestException("Некоторые вложения не найдены или недоступны.")
    }

    val allUnbound = rows.all { it[Attachments.commentId] == null && it[Attachments.letterId] == null }
    if (!allUnbound) {
        throw ConflictException("Некоторые вложения уже привязаны к другому комментарию или письму.")
    }
}

private fun attachFilesToLetter(letterId: Long, senderId: Long, fileIds: List<Long>) {
    val updated = Attachments.update({
        (Attachments.id inList fileIds) and
            (Attachments.uploaderId eq senderId) and
            Attachments.commentId.isNull() and
            Attachments.letterId.isNull()
    }) {
        it[Attachments.letterId] = letterId
    }
    if (updated != fileIds.size) {
        throw ConflictException("Некоторые вложения уже привязаны или недоступны.")
    }
}

private fun hydrateLetters(headers: List<LetterHeader>): List<LetterRecord> {
    if (headers.isEmpty()) return emptyList()

    val letterIds = headers.map { it.id }
    val recipientsByLetter = (LetterRecipients innerJoin Users)
        .select(LetterRecipients.letterId, LetterRecipients.userId, Users.fullName, LetterRecipients.readAt)
        .where { LetterRecipients.letterId inList letterIds }
        .orderBy(LetterRecipients.userId to SortOrder.ASC)
        .groupBy(
            keySelector = { it[LetterRecipients.letterId].value },
            valueTransform = { row ->
                LetterRecipientRecord(
                    userId = row[LetterRecipients.userId].value,
                    fullName = row[Users.fullName],
                    readAt = row[LetterRecipients.readAt],
                )
            },
        )

    val attachmentsByLetter = Attachments.selectAll()
        .where { Attachments.letterId inList letterIds }
        .orderBy(Attachments.id to SortOrder.ASC)
        .map { it.toLetterAttachmentRecord() }
        .groupBy { it.letterId }

    return headers.map { header ->
        LetterRecord(
            id = header.id,
            senderId = header.senderId,
            senderName = header.senderName,
            recipients = recipientsByLetter[header.id].orEmpty(),
            subject = header.subject,
            body = header.body,
            sentAt = header.sentAt,
            files = attachmentsByLetter[header.id].orEmpty(),
        )
    }
}

private fun ResultRow.toLetterHeader(): LetterHeader = LetterHeader(
    id = this[Letters.id].value,
    senderId = this[Letters.senderId].value,
    senderName = this[Users.fullName],
    subject = this[Letters.subject],
    body = this[Letters.body],
    sentAt = this[Letters.sentAt],
)

private fun ResultRow.toLetterAttachmentRecord(): LetterAttachmentRecord = LetterAttachmentRecord(
    id = this[Attachments.id].value,
    letterId = this[Attachments.letterId]?.value,
    uploaderId = this[Attachments.uploaderId].value,
    fileName = this[Attachments.fileName],
    size = this[Attachments.size],
)
