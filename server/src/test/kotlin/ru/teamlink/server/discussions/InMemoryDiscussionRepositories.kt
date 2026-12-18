package ru.teamlink.server.discussions

import ru.teamlink.server.auth.UserRepository
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.files.InMemoryFileRepository
import ru.teamlink.shared.model.TopicStatus
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong

class InMemoryCategoryRepository : CategoryRepository {
    private val sequence = AtomicLong(0L)
    private val categories = LinkedHashMap<Long, CategoryRecord>()

    init {
        seedStandard("Задача", "#3B82F6")
        seedStandard("Ошибка в системе", "#EF4444")
        seedStandard("Вопрос", "#F59E0B")
        seedStandard("Прочее", "#6B7280")
    }

    override fun findAvailableForProject(projectId: Long): List<CategoryRecord> =
        categories.values
            .filter { it.projectId == null || it.projectId == projectId }
            .sortedWith(compareBy<CategoryRecord> { it.projectId != null }.thenBy { it.id })

    override fun findById(id: Long): CategoryRecord? = categories[id]

    override fun create(data: NewCategoryData): CategoryRecord {
        val id = sequence.incrementAndGet()
        val record = CategoryRecord(id = id, projectId = data.projectId, name = data.name, color = data.color)
        categories[id] = record
        return record
    }

    override fun update(id: Long, data: UpdateCategoryData): CategoryRecord? {
        val current = categories[id] ?: return null
        val updated = current.copy(name = data.name, color = data.color)
        categories[id] = updated
        return updated
    }

    private fun seedStandard(name: String, color: String) {
        val id = sequence.incrementAndGet()
        categories[id] = CategoryRecord(id = id, projectId = null, name = name, color = color)
    }
}

class InMemoryTopicRepository(
    private val userRepository: UserRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val lastCommentTimestamp: (Long) -> OffsetDateTime? = { null },
) : TopicRepository {
    private val sequence = AtomicLong(0L)
    private val topics = LinkedHashMap<Long, StoredTopic>()

    override fun findByProject(projectId: Long, filter: TopicFilter): List<TopicRecord> =
        topics.values
            .filter { topic ->
                topic.projectId == projectId &&
                    (filter.categoryId == null || topic.categoryId == filter.categoryId) &&
                    (filter.status == null || topic.status == filter.status)
            }
            .map { it.toRecord() }
            .sortedWith(compareByDescending<TopicRecord> { it.lastActivityAt }.thenByDescending { it.id })

    override fun findById(id: Long): TopicRecord? = topics[id]?.toRecord()

    override fun create(data: NewTopicData): TopicRecord {
        val id = sequence.incrementAndGet()
        val stored = StoredTopic(
            id = id,
            projectId = data.projectId,
            categoryId = data.categoryId,
            authorId = data.authorId,
            title = data.title,
            body = data.body,
            status = TopicStatus.OPEN,
            createdAt = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC),
        )
        topics[id] = stored
        return stored.toRecord()
    }

    override fun update(id: Long, data: UpdateTopicData): TopicRecord? {
        val current = topics[id] ?: return null
        val updated = current.copy(
            title = data.title ?: current.title,
            body = data.body ?: current.body,
            categoryId = data.categoryId ?: current.categoryId,
            status = data.status ?: current.status,
        )
        topics[id] = updated
        return updated.toRecord()
    }

    private fun StoredTopic.toRecord(): TopicRecord {
        val author = checkNotNull(userRepository.findById(authorId)) {
            "User $authorId not found in InMemoryUserRepository"
        }
        val latestComment = lastCommentTimestamp(id)
        val activity = if (latestComment != null && latestComment.isAfter(createdAt)) latestComment else createdAt
        return TopicRecord(
            id = id,
            projectId = projectId,
            categoryId = categoryId,
            authorId = authorId,
            authorName = author.fullName,
            title = title,
            body = body,
            status = status,
            createdAt = createdAt,
            lastActivityAt = activity,
        )
    }

    private data class StoredTopic(
        val id: Long,
        val projectId: Long,
        val categoryId: Long,
        val authorId: Long,
        val title: String,
        val body: String,
        val status: TopicStatus,
        val createdAt: OffsetDateTime,
    )
}

class InMemoryCommentRepository(
    private val userRepository: UserRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val fileRepository: InMemoryFileRepository? = null,
    private val projectForTopic: (Long) -> Long? = { null },
) : CommentRepository {
    private val commentSequence = AtomicLong(0L)
    private val attachmentSequence = AtomicLong(0L)
    private val comments = LinkedHashMap<Long, StoredComment>()
    private val attachments = LinkedHashMap<Long, AttachmentRecord>()
    private val readMarks = LinkedHashMap<Pair<Long, Long>, Long>()

    fun seedPendingAttachment(
        uploaderId: Long,
        fileName: String,
        size: Long,
        commentId: Long? = null,
        letterId: Long? = null,
    ): AttachmentRecord {
        val id = attachmentSequence.incrementAndGet()
        val record = AttachmentRecord(
            id = id,
            commentId = commentId,
            letterId = letterId,
            uploaderId = uploaderId,
            fileName = fileName,
            size = size,
        )
        attachments[id] = record
        return record
    }

    fun latestActivityForTopic(topicId: Long): OffsetDateTime? =
        comments.values
            .filter { it.topicId == topicId }
            .mapNotNull { comment ->
                val edited = comment.editedAt
                if (edited != null && edited.isAfter(comment.createdAt)) edited else comment.createdAt
            }
            .maxOrNull()

    override fun findByTopic(topicId: Long): List<CommentRecord> =
        comments.values
            .filter { it.topicId == topicId }
            .sortedWith(compareBy<StoredComment> { it.createdAt }.thenBy { it.id })
            .map { it.toRecord() }

    override fun findById(id: Long): CommentRecord? = comments[id]?.toRecord()

    override fun create(data: NewCommentData): CommentRecord {
        val externalFiles = fileRepository
        if (externalFiles == null && data.fileIds.isNotEmpty()) {
            validateLocalAttachments(data.fileIds, data.authorId)
        }

        val id = commentSequence.incrementAndGet()
        if (externalFiles != null && data.fileIds.isNotEmpty()) {
            val projectId = checkNotNull(projectForTopic(data.topicId)) {
                "Project not found for topic ${data.topicId}"
            }
            externalFiles.attachToComment(data.fileIds, data.authorId, id, projectId)
        }

        val stored = StoredComment(
            id = id,
            topicId = data.topicId,
            authorId = data.authorId,
            body = data.body,
            createdAt = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC),
            editedAt = null,
        )
        comments[id] = stored

        if (externalFiles == null) {
            data.fileIds.forEach { fileId ->
                val current = checkNotNull(attachments[fileId])
                attachments[fileId] = current.copy(commentId = id)
            }
        }

        return stored.toRecord()
    }

    private fun validateLocalAttachments(fileIds: List<Long>, authorId: Long) {
        val found = fileIds.mapNotNull { attachments[it] }
        val allValid = found.size == fileIds.size && found.all { attachment ->
            attachment.uploaderId == authorId &&
                attachment.commentId == null &&
                attachment.letterId == null
        }
        if (!allValid) {
            throw BadRequestException("Некоторые вложения недоступны или уже привязаны.")
        }
    }

    override fun update(id: Long, data: UpdateCommentData): CommentRecord? {
        val current = comments[id] ?: return null
        val updated = current.copy(body = data.body, editedAt = data.editedAt)
        comments[id] = updated
        return updated.toRecord()
    }

    override fun markRead(topicId: Long, userId: Long, throughCommentId: Long, readAt: OffsetDateTime) {
        val key = topicId to userId
        val existing = readMarks[key] ?: 0L
        readMarks[key] = maxOf(existing, throughCommentId)
    }

    override fun countUnreadByProject(userId: Long, projectIds: List<Long>): Map<Long, Int> {
        val idSet = projectIds.toSet()
        if (idSet.isEmpty()) return emptyMap()
        val counts = LinkedHashMap<Long, Int>()
        comments.values.forEach { comment ->
            val projectId = projectForTopic(comment.topicId) ?: return@forEach
            if (projectId !in idSet || comment.authorId == userId) return@forEach
            val lastRead = readMarks[comment.topicId to userId] ?: 0L
            if (comment.id > lastRead) {
                counts[projectId] = (counts[projectId] ?: 0) + 1
            }
        }
        return counts
    }

    private fun StoredComment.toRecord(): CommentRecord {
        val author = checkNotNull(userRepository.findById(authorId)) {
            "User $authorId not found in InMemoryUserRepository"
        }
        val files = fileRepository?.findByComment(id) ?: attachments.values
            .filter { it.commentId == id }
            .sortedBy { it.id }
        return CommentRecord(
            id = id,
            topicId = topicId,
            authorId = authorId,
            authorName = author.fullName,
            body = body,
            createdAt = createdAt,
            editedAt = editedAt,
            files = files,
        )
    }

    private data class StoredComment(
        val id: Long,
        val topicId: Long,
        val authorId: Long,
        val body: String,
        val createdAt: OffsetDateTime,
        val editedAt: OffsetDateTime?,
    )
}
