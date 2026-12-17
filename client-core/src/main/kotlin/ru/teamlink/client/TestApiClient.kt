package ru.teamlink.client

import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.model.Role

// Включается только через TEAMLINK_AUTH_MOCK=true, пока серверная авторизация в разработке.
internal class TestApiClient : DesktopApi {
    private val messages = TestMessages()

    override fun chat(session: ClientSession): ChatApi = messages.dialog(session.user) {
        accounts[session.token] == session.user
    }

    private val projects = TestProjects()
    private val accounts = mapOf(
        "manager@teamlink.test" to CurrentUser(1, "Менеджер", Role.MANAGER),
        "executor@teamlink.test" to CurrentUser(2, "Исполнитель", Role.EXECUTOR),
        "admin@teamlink.test" to CurrentUser(3, "Администратор", Role.ADMIN),
    )

    override suspend fun login(server: String, request: LoginRequest): LoginResponse {
        if (request.email !in accounts || request.password != "test") throw LoginFailure(INVALID_LOGIN)
        return LoginResponse(request.email)
    }

    override suspend fun currentUser(server: String, token: String): CurrentUser =
        accounts[token] ?: throw LoginFailure(INVALID_LOGIN)

    override fun projects(session: ClientSession): ProjectApi {
        val user = accounts[session.token]
        if (user != session.user || user.role != Role.MANAGER) throw ProjectFailure("Требуются права менеджера.")
        return projects
    }

    override fun close() = Unit
}
