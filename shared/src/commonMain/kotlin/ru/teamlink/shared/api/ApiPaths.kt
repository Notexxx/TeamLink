package ru.teamlink.shared.api

object ApiPaths {
    const val API_V1 = "/api/v1"
    const val USERS = "$API_V1/users"

    fun user(id: Long) = "$USERS/$id"

    const val PROJECTS = "$API_V1/projects"
    const val HEALTH = "$API_V1/health"
    const val LOGIN = "$API_V1/auth/login"
    const val ME = "$API_V1/users/me"
}
