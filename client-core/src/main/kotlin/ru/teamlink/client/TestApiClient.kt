package ru.teamlink.client

import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.model.Role

// Тестовые данные изолированы от сервера и включаются только через TEAMLINK_AUTH_MOCK=true.
internal class TestApiClient : DesktopApi {
    private val messages = TestMessages()

    override fun chat(session: ClientSession): ChatApi = messages.dialog(session.user) {
        accounts[session.token] == session.user
    }

    private val projects = TestProjects()
    private val discussions = TestTopics(projects)
    private val accounts = mapOf(
        "manager@teamlink.test" to CurrentUser(1, "Менеджер", Role.MANAGER),
        "executor@teamlink.test" to CurrentUser(2, "Исполнитель", Role.EXECUTOR),
        "admin@teamlink.test" to CurrentUser(3, "Администратор", Role.ADMIN),
    ).let(::TestDirectory)

    override suspend fun probe(server: String) = ConnectionStatus.TEST_MODE

    override suspend fun login(server: String, request: LoginRequest): LoginResponse {
        val normalized = request.copy(email = request.email.trim())
        return accounts.login(normalized)
    }

    private val letters = TestMail()

    override fun mail(session: ClientSession): MailApi = letters.mailbox(session.user, chat(session))

    override fun admin(session: ClientSession): AdminApi = accounts.admin(session, projects)

    override suspend fun currentUser(server: String, token: String): CurrentUser =
        accounts[token] ?: throw LoginFailure(INVALID_LOGIN)

    override fun topics(session: ClientSession): TopicApi {
        projects(session)
        return discussions
    }

    override fun projects(session: ClientSession): ProjectApi {
        val user = accounts[session.token]
        if (user != session.user || user.role != Role.MANAGER) throw ProjectFailure("Требуются права менеджера.")
        return projects
    }

    override suspend fun myProjects(session: ClientSession): List<ProjectDto> {
        if (accounts[session.token] != session.user) throw ProjectFailure("Войдите заново.", expired = true)
        val assigned = if (session.user.role == Role.EXECUTOR) executorComments else emptyMap()
        return projects.list()
            .filter { it.ownerId == session.user.id || it.id in assigned }
            .map { it.copy(unreadCommentCount = assigned[it.id] ?: 0) }
    }

    override fun close() = Unit

    private companion object {
        val executorComments = mapOf(1L to 3, 2L to 1, 3L to 0)
    }
}
