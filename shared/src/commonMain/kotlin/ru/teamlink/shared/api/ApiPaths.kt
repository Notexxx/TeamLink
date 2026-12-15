package ru.teamlink.shared.api

object ApiPaths {
    const val API_V1 = "/api/v1"
    const val PROJECTS = "$API_V1/projects"
    const val PROJECT_MEMBERS = "$PROJECTS/{id}/members"
    const val HEALTH = "$API_V1/health"
    const val LOGIN = "$API_V1/auth/login"
    const val ME = "$API_V1/users/me"

    fun projectMembers(projectId: Long): String = PROJECT_MEMBERS.replace("{id}", projectId.toString())
}
