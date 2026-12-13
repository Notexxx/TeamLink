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
data class CurrentUser(val id: Long, val fullName: String, val role: Role)
