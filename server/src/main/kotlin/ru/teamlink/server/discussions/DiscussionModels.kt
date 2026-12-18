package ru.teamlink.server.discussions

import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.model.TopicStatus
import java.time.OffsetDateTime
import kotlin.time.toKotlinInstant

data class CategoryRecord(
    val id: Long,
    val projectId: Long?,
    val name: String,
    val color: String,
) {
    fun toDto(): TopicCategory = TopicCategory(
        id = id,
        name = name,
        color = color,
        projectId = projectId,
    )
}

data class NewCategoryData(
    val projectId: Long,
    val name: String,
    val color: String,
)

data class UpdateCategoryData(
    val name: String,
    val color: String,
)

data class TopicFilter(
    val categoryId: Long? = null,
    val status: TopicStatus? = null,
)

data class TopicRecord(
    val id: Long,
    val projectId: Long,
    val categoryId: Long,
    val authorId: Long,
    val authorName: String,
    val title: String,
    val body: String,
    val status: TopicStatus,
    val createdAt: OffsetDateTime,
    val lastActivityAt: OffsetDateTime,
) {
    fun toDto(): Topic = Topic(
        id = id,
        categoryId = categoryId,
        title = title,
        body = body,
        author = TopicAuthor(id = authorId, fullName = authorName),
        status = status,
        lastActivityAt = lastActivityAt.toInstant().toKotlinInstant(),
    )
}

data class NewTopicData(
    val projectId: Long,
    val categoryId: Long,
    val authorId: Long,
    val title: String,
    val body: String,
)

data class UpdateTopicData(
    val title: String? = null,
    val body: String? = null,
    val categoryId: Long? = null,
    val status: TopicStatus? = null,
)

data class AttachmentRecord(
    val id: Long,
    val commentId: Long?,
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

data class CommentRecord(
    val id: Long,
    val topicId: Long,
    val authorId: Long,
    val authorName: String,
    val body: String,
    val createdAt: OffsetDateTime,
    val editedAt: OffsetDateTime?,
    val files: List<AttachmentRecord> = emptyList(),
) {
    fun toDto(): Comment = Comment(
        id = id,
        author = TopicAuthor(id = authorId, fullName = authorName),
        body = body,
        createdAt = createdAt.toInstant().toKotlinInstant(),
        editedAt = editedAt?.toInstant()?.toKotlinInstant(),
        files = files.map { it.toDto() },
    )
}

data class NewCommentData(
    val topicId: Long,
    val authorId: Long,
    val body: String,
    val fileIds: List<Long> = emptyList(),
)

data class UpdateCommentData(
    val body: String,
    val editedAt: OffsetDateTime,
)
