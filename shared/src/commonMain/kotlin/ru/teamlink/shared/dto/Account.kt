package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.Role
import kotlin.time.Instant

@Serializable
data class Account(
    val id: Long,
    val fullName: String,
    val email: String,
    val role: Role,
    val isActive: Boolean,
    val lockedUntil: Instant? = null,
)

@Serializable
data class CreateAccount(val fullName: String, val email: String, val role: Role) {
    fun error(): String? = when {
        fullName.isBlank() -> "Введите ФИО."
        fullName.length > FIELD_LIMIT -> "В ФИО допустимо до $FIELD_LIMIT символов."
        email.length > FIELD_LIMIT || !email.matches(ADDRESS) -> "Проверьте адрес электронной почты."
        else -> null
    }
}

@Serializable
data class AccountCreated(val account: Account, val temporaryPassword: String) {
    override fun toString() = "AccountCreated(***)"
}

@Serializable
data class AccountChange(val role: Role? = null, val isActive: Boolean? = null, val unlock: Boolean? = null) {
    fun error(self: Boolean): String? = when {
        role == null && isActive == null && unlock != true -> "Выберите изменение."
        self && (isActive == false || (role != null && role != Role.ADMIN)) -> "Нельзя лишить себя доступа."
        else -> null
    }
}

private const val FIELD_LIMIT = 255
private val ADDRESS = Regex("""[^@\s]+@[^@\s.]+(?:\.[^@\s.]+)+""")
