package ru.teamlink.shared.api

object ApiPaths {
    const val API_V1 = "/api/v1"
    const val PROJECTS = "$API_V1/projects"
    const val ALL_PROJECTS = "$PROJECTS?scope=all"
    const val PROJECT_MEMBERS = "$PROJECTS/{id}/members"
    const val HEALTH = "$API_V1/health"
    const val CONTACTS = "$API_V1/contacts"
    const val MESSAGES = "$API_V1/messages"
    const val MESSAGE_READ = "$MESSAGES/read"
    const val SEARCH = "$API_V1/search"
    const val NOTICES = "$API_V1/notifications"
    const val MAIL = "$API_V1/mail"

    fun folder(sent: Boolean) = if (sent) "$MAIL/sent" else "$MAIL/inbox"
    fun letter(id: Long) = "$MAIL/$id"

    const val WS = "/ws"
    const val LOGIN = "$API_V1/auth/login"

    fun categories(projectId: Long) = "$PROJECTS/$projectId/categories"
    fun category(id: Long) = "$API_V1/categories/$id"
    fun topics(projectId: Long) = "$PROJECTS/$projectId/topics"
    fun topic(topicId: Long) = "$API_V1/topics/$topicId"
    fun comments(topicId: Long) = "${topic(topicId)}/comments"
    fun comment(id: Long) = "$API_V1/comments/$id"

    const val ME = "$API_V1/users/me"
    const val PASSWORD = "$ME/password"
    const val USERS = "$API_V1/users"

    fun user(id: Long) = "$USERS/$id"

    fun projectMembers(projectId: Long): String = PROJECT_MEMBERS.replace("{id}", projectId.toString())
    fun member(projectId: Long, userId: Long) = "${projectMembers(projectId)}/$userId"
}

fun ApiPaths.project(id: Long) = "$PROJECTS/$id"

fun ApiPaths.readComments(topicId: Long) = "${comments(topicId)}/read"
