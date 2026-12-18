package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.TopicStatus
import kotlin.time.Instant

@Serializable
data class TopicCategory(val id: Long, val name: String, val color: String = "#6B7280", val projectId: Long? = null)

@Serializable
data class TopicAuthor(val id: Long, val fullName: String)

@Serializable
data class CategoryChange(val name: String, val color: String) {
    fun error(rows: List<TopicCategory>, id: Long?): String? = when {
        name.isBlank() -> "Введите название категории."
        name.length > CATEGORY_LIMIT -> "В названии допустимо до $CATEGORY_LIMIT символов."
        !color.matches(HEX_COLOR) -> "Укажите цвет в формате #RRGGBB."
        rows.any { it.id != id && it.name.equals(name.trim(), true) } -> "Такая категория уже есть."
        else -> null
    }
}

private const val CATEGORY_LIMIT = 100
private val HEX_COLOR = Regex("#[0-9a-fA-F]{6}")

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
