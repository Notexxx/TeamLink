package ru.teamlink.server.projects

import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import java.time.OffsetDateTime
import kotlin.time.toKotlinInstant

data class ProjectRecord(
    val id: Long,
    val name: String,
    val description: String,
    val ownerId: Long,
    val isArchived: Boolean,
    val createdAt: OffsetDateTime,
    val memberCount: Int,
    val openTopicCount: Int,
) {
    fun toProjectDto(unreadCommentCount: Int? = null): ProjectDto = ProjectDto(
        id = id,
        ownerId = ownerId,
        name = name,
        description = description,
        isArchived = isArchived,
        memberCount = memberCount,
        openTopicCount = openTopicCount,
        unreadCommentCount = unreadCommentCount,
    )
}

data class ProjectMemberRecord(
    val projectId: Long,
    val userId: Long,
    val fullName: String,
    val email: String,
    val joinedAt: OffsetDateTime,
    val isActive: Boolean,
) {
    fun toProjectMemberDto(): ProjectMemberDto = ProjectMemberDto(
        userId = userId,
        fullName = fullName,
        email = email,
        joinedAt = joinedAt.toInstant().toKotlinInstant(),
    )
}

data class NewProjectData(
    val name: String,
    val description: String,
    val ownerId: Long,
)

data class UpdateProjectData(
    val name: String? = null,
    val description: String? = null,
    val isArchived: Boolean? = null,
    val ownerId: Long? = null,
)
