package ru.teamlink.server.auth

import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.model.Role
import java.time.OffsetDateTime

data class AuthenticatedUser(
    val id: Long,
    val email: String,
    val role: Role,
)

data class UserRecord(
    val id: Long,
    val email: String,
    val fullName: String,
    val passwordHash: String,
    val role: Role,
    val isActive: Boolean,
    val emailNotify: Boolean,
    val failedLogins: Int,
    val lockedUntil: OffsetDateTime?,
) {
    fun toCurrentUser(): CurrentUser = CurrentUser(
        id = id,
        fullName = fullName,
        role = role,
    )

    fun toUserDto(): UserDto = UserDto(
        id = id,
        email = email,
        fullName = fullName,
        role = role,
        isActive = isActive,
        emailNotify = emailNotify,
    )

    override fun toString(): String =
        "UserRecord(id=$id, email=$email, fullName=$fullName, role=$role, isActive=$isActive)"
}
