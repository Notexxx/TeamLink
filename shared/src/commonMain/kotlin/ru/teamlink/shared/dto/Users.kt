package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.Role

@Serializable
data class UserDto(
    val id: Long,
    val email: String,
    val fullName: String,
    val role: Role,
    val isActive: Boolean,
    val emailNotify: Boolean,
)

@Serializable
data class CreateUserRequest(
    val email: String,
    val fullName: String,
    val password: String,
    val role: Role,
) {
    override fun toString(): String = "CreateUserRequest(email=$email, fullName=$fullName, role=$role, password=***)"
}

@Serializable
data class UpdateUserRequest(
    val fullName: String? = null,
    val role: Role? = null,
    val isActive: Boolean? = null,
    val password: String? = null,
    val emailNotify: Boolean? = null,
) {
    override fun toString(): String =
        "UpdateUserRequest(fullName=$fullName, role=$role, isActive=$isActive, emailNotify=$emailNotify, password=***)"
}
