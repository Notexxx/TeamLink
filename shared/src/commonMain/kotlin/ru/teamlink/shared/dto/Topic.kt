package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.TopicStatus
import kotlin.time.Instant

@Serializable
data class TopicCategory(val id: Long, val name: String, val color: String = "#6B7280", val projectId: Long? = null)

@Serializable
data class TopicAuthor(val id: Long, val fullName: String)

@Serializable
data class Topic(
    val id: Long,
    val categoryId: Long,
    val title: String,
    val body: String,
    val author: TopicAuthor,
    val status: TopicStatus,
    val lastActivityAt: Instant,
)

@Serializable
data class TopicDraft(val title: String, val body: String, val categoryId: Long) {
    fun titleError(): String? = when {
        title.isBlank() -> "Введите заголовок темы."
        title.trim().length > TITLE_LIMIT -> "В заголовке допустимо до $TITLE_LIMIT символов."
        else -> null
    }
}

private const val TITLE_LIMIT = 300

@Serializable
data class TopicChange(
    val title: String? = null,
    val body: String? = null,
    val categoryId: Long? = null,
    val status: TopicStatus? = null,
)
