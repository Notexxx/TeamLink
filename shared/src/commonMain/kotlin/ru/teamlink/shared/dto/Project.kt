package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class ProjectDto(
    val id: Long,
    val ownerId: Long,
    val name: String,
    val description: String,
    val isArchived: Boolean,
    val memberCount: Int,
    val openTopicCount: Int,
    val unreadCommentCount: Int? = null,
)

@Serializable
data class ProjectMemberDto(
    val userId: Long,
    val fullName: String,
    val email: String,
    val joinedAt: Instant,
)

@Serializable
data class CreateProjectRequest(val name: String, val description: String)

@Serializable
data class TransferProject(val ownerId: Long)

@Serializable
data class UpdateProjectRequest(
    val name: String? = null,
    val description: String? = null,
    val isArchived: Boolean? = null,
)

const val PROJECT_NAME_LIMIT = 200

fun projectNameError(name: String, owned: List<ProjectDto>, editingId: Long?): String? {
    val value = name.trim()
    return when {
        value.isEmpty() -> "Введите название проекта."
        value.length > PROJECT_NAME_LIMIT -> "В названии допустимо до $PROJECT_NAME_LIMIT символов."
        owned.any { it.id != editingId && it.name.equals(value, ignoreCase = true) } -> DUPLICATE_PROJECT
        else -> null
    }
}

const val DUPLICATE_PROJECT = "У вас уже есть проект с таким названием."
