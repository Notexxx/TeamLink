package ru.teamlink.client

import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.model.Role

// Тестовые данные изолированы от сервера и включаются только через TEAMLINK_AUTH_MOCK=true.
internal class TestApiClient : DesktopApi {
    override val notices = TestNotices { accounts.canWork(it) }
    private val messages = TestMessages(notices) { accounts.contacts() }

    override fun chat(session: ClientSession): ChatApi = messages.dialog(session.user) {
        accounts.canWork(session)
    }

    private val projects = TestProjects(notices) { accounts.contacts() }
    private val discussions = TestTopics(projects, notices)
    private val accounts = mapOf(
        "manager@teamlink.test" to CurrentUser(1, "Менеджер", Role.MANAGER),
        "executor@teamlink.test" to CurrentUser(2, "Исполнитель", Role.EXECUTOR),
        "admin@teamlink.test" to CurrentUser(3, "Администратор", Role.ADMIN),
        "orlova@teamlink.test" to CurrentUser(4, "Мария Орлова", Role.EXECUTOR),
        "petrov@teamlink.test" to CurrentUser(5, "Антон Петров", Role.EXECUTOR),
        "belova@teamlink.test" to CurrentUser(6, "Анна Белова", Role.EXECUTOR),
        "popov@teamlink.test" to CurrentUser(7, "Илья Попов", Role.EXECUTOR),
        "ivanov@teamlink.test" to CurrentUser(8, "Иван Иванов", Role.MANAGER),
    ).let(::TestDirectory)

    override val profile: ProfileApi = accounts.profile

    override suspend fun probe(server: String) = ConnectionStatus.TEST_MODE

    override suspend fun login(server: String, request: LoginRequest): LoginResponse {
        val normalized = request.copy(email = request.email.trim())
        return accounts.login(normalized)
    }

    private val letters = TestMail(notices)
    override val search: SearchApi = TestSearch(this)

    override fun mail(session: ClientSession): MailApi = letters.mailbox(session.user, chat(session))

    override fun admin(session: ClientSession): AdminApi = accounts.admin(session, projects)

    override suspend fun currentUser(server: String, token: String): CurrentUser =
        accounts[token] ?: throw LoginFailure(INVALID_LOGIN)

    override fun topics(session: ClientSession): TopicApi =
        discussions.forUser(session.user) { accounts.canWork(session) }

    override fun projects(session: ClientSession): ProjectApi {
        if (!accounts.canWork(session) || session.user.role != Role.MANAGER) {
            throw ProjectFailure("Требуются права менеджера.")
        }
        return projects.ownedBy(session.user.id) { accounts.canWork(session) }
    }

    override suspend fun myProjects(session: ClientSession): List<ProjectDto> {
        if (!accounts.canWork(session)) throw ProjectFailure("Войдите заново.", expired = true)
        val assigned = if (session.user.id == 2L) executorComments else emptyMap()
        return projects.list()
            .filter { project -> projects.members(project.id).any { it.userId == session.user.id } }
            .map { project ->
                val count = discussions.unread(session.user.id, project, includeSeeded = project.id in assigned)
                project.copy(unreadCommentCount = count)
            }
    }

    override fun close() = Unit
}
