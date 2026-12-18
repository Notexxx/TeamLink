package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.Role

@Serializable
data class LoginRequest(val email: String, val password: String) {
    override fun toString(): String = "LoginRequest(***)"
}

@Serializable
data class LoginResponse(val token: String) {
    override fun toString(): String = "LoginResponse(***)"
}

@Serializable
data class CurrentUser(
    val id: Long,
    val fullName: String,
    val role: Role,
    val position: String = "",
    val emailNotify: Boolean = true,
    val mustChangePassword: Boolean = false,
)

@Serializable
data class PasswordChange(val previous: String, val replacement: String) {
    override fun toString() = "PasswordChange(***)"

    fun error(): String? = when {
        previous.isBlank() || replacement.isBlank() -> "Заполните оба поля пароля."
        replacement.length < MIN_PASSWORD_LENGTH -> "Пароль должен содержать не менее $MIN_PASSWORD_LENGTH символов."
        replacement == previous -> "Новый пароль должен отличаться от текущего."
        else -> null
    }
}

@Serializable
data class ProfileChange(val fullName: String, val position: String, val emailNotify: Boolean) {
    fun error(): String? = when {
        fullName.isBlank() -> "Введите ФИО."
        fullName.length > NAME_LIMIT -> "В ФИО допустимо до $NAME_LIMIT символов."
        position.length > NAME_LIMIT -> "В должности допустимо до $NAME_LIMIT символов."
        else -> null
    }
}

private const val NAME_LIMIT = 255
