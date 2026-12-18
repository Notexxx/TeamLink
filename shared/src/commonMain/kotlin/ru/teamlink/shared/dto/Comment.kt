package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class ReadComments(val through: Long)

@Serializable
data class Comment(
    val id: Long,
    val author: TopicAuthor,
    val body: String,
    val createdAt: Instant,
    val editedAt: Instant? = null,
    val files: List<Attachment> = emptyList(),
)

@Serializable
data class AddComment(val body: String, val fileIds: List<Long>)

@Serializable
data class EditComment(val body: String)
