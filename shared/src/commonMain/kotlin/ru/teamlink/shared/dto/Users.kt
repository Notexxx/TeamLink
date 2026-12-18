package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.Role
import kotlin.time.Instant

@Serializable
data class UserDto(
    val id: Long,
    val email: String,
    val fullName: String,
    val role: Role,
    val isActive: Boolean,
    val emailNotify: Boolean,
    val lockedUntil: Instant? = null,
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
    val unlock: Boolean? = null,
) {
    override fun toString(): String =
        "UpdateUserRequest(fullName=$fullName, role=$role, isActive=$isActive, emailNotify=$emailNotify, password=***)"
}

fun CreateUserRequest.error(): String? = when {
    fullName.isBlank() -> "Введите ФИО."
    fullName.length > USER_FIELD_LIMIT -> "В ФИО допустимо до $USER_FIELD_LIMIT символов."
    email.length > USER_FIELD_LIMIT || !email.matches(USER_ADDRESS) -> "Проверьте адрес электронной почты."
    password.length < MIN_PASSWORD_LENGTH -> "Пароль должен содержать не менее $MIN_PASSWORD_LENGTH символов."
    else -> null
}

fun UpdateUserRequest.error(self: Boolean): String? = when {
    unlock != true && this == UpdateUserRequest(unlock = unlock) -> "Выберите изменение."
    self && (isActive == false || (role != null && role != Role.ADMIN)) -> "Нельзя лишить себя доступа."
    else -> null
}

private const val USER_FIELD_LIMIT = 255
internal const val MIN_PASSWORD_LENGTH = 6
private val USER_ADDRESS = Regex("""[^@\s]+@[^@\s]+""")
