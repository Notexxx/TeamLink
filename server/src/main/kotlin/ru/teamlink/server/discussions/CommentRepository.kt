package ru.teamlink.server.discussions

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.db.tables.Attachments
import ru.teamlink.server.db.tables.Comments
import ru.teamlink.server.db.tables.Users

interface CommentRepository {
    fun findByTopic(topicId: Long): List<CommentRecord>
    fun findById(id: Long): CommentRecord?
    fun create(data: NewCommentData): CommentRecord
    fun update(id: Long, data: UpdateCommentData): CommentRecord?
}

class ExposedCommentRepository : CommentRepository {
    override fun findByTopic(topicId: Long): List<CommentRecord> = transaction {
        val rows = (Comments innerJoin Users)
            .selectAll()
            .where { Comments.topicId eq topicId }
            .orderBy(Comments.createdAt to SortOrder.ASC, Comments.id to SortOrder.ASC)
            .toList()
        loadCommentRecords(rows)
    }

    override fun findById(id: Long): CommentRecord? = transaction {
        val row = (Comments innerJoin Users)
            .selectAll()
            .where { Comments.id eq id }
            .singleOrNull()
            ?: return@transaction null
        loadCommentRecords(listOf(row)).single()
    }

    override fun create(data: NewCommentData): CommentRecord = transaction {
        if (data.fileIds.isNotEmpty()) {
            validateAttachableFiles(data.fileIds, data.authorId)
        }

        val commentId = Comments.insertAndGetId {
            it[topicId] = data.topicId
            it[authorId] = data.authorId
            it[body] = data.body
        }.value

        if (data.fileIds.isNotEmpty()) {
            Attachments.update({ Attachments.id inList data.fileIds }) {
                it[Attachments.commentId] = commentId
            }
        }

        val row = (Comments innerJoin Users)
            .selectAll()
            .where { Comments.id eq commentId }
            .single()
        loadCommentRecords(listOf(row)).single()
    }

    override fun update(id: Long, data: UpdateCommentData): CommentRecord? = transaction {
        val updatedCount = Comments.update({ Comments.id eq id }) {
            it[body] = data.body
            it[editedAt] = data.editedAt
        }
        if (updatedCount == 0) {
            null
        } else {
            val row = (Comments innerJoin Users)
                .selectAll()
                .where { Comments.id eq id }
                .singleOrNull()
                ?: return@transaction null
            loadCommentRecords(listOf(row)).single()
        }
    }
}

private fun validateAttachableFiles(fileIds: List<Long>, authorId: Long) {
    val rows = Attachments.selectAll()
        .where { Attachments.id inList fileIds }
        .toList()

    val allValid = rows.size == fileIds.size && rows.all { row ->
        row[Attachments.uploaderId].value == authorId &&
            row[Attachments.commentId] == null &&
            row[Attachments.letterId] == null
    }
    if (!allValid) {
        throw BadRequestException("Некоторые вложения недоступны или уже привязаны.")
    }
}

private fun loadCommentRecords(rows: List<ResultRow>): List<CommentRecord> {
    if (rows.isEmpty()) return emptyList()

    val commentIds = rows.map { it[Comments.id].value }
    val attachmentsByComment = Attachments.selectAll()
        .where { Attachments.commentId inList commentIds }
        .orderBy(Attachments.id to SortOrder.ASC)
        .map { it.toAttachmentRecord() }
        .groupBy { it.commentId }

    return rows.map { row ->
        val commentId = row[Comments.id].value
        CommentRecord(
            id = commentId,
            topicId = row[Comments.topicId].value,
            authorId = row[Comments.authorId].value,
            authorName = row[Users.fullName],
            body = row[Comments.body],
            createdAt = row[Comments.createdAt],
            editedAt = row[Comments.editedAt],
            files = attachmentsByComment[commentId].orEmpty(),
        )
    }
}

private fun ResultRow.toAttachmentRecord(): AttachmentRecord = AttachmentRecord(
    id = this[Attachments.id].value,
    commentId = this[Attachments.commentId]?.value,
    letterId = this[Attachments.letterId]?.value,
    uploaderId = this[Attachments.uploaderId].value,
    fileName = this[Attachments.fileName],
    size = this[Attachments.size],
)
