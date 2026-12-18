package ru.teamlink.server.projects

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.DiscussionRepositories
import ru.teamlink.server.MessagingDependencies
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.UpdateUserData
import ru.teamlink.server.discussions.InMemoryCategoryRepository
import ru.teamlink.server.discussions.InMemoryCommentRepository
import ru.teamlink.server.discussions.InMemoryTopicRepository
import ru.teamlink.server.messaging.InMemoryMessageRepository
import ru.teamlink.server.notifications.InMemoryNotificationRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.ErrorResponse
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import ru.teamlink.shared.dto.UpdateProjectRequest

class ProjectRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `unauthenticated access to projects returns 401`() = testApplication {
        configureTestApp()

        val response = client.get(ApiPaths.PROJECTS)

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `manager creates, renames, archives, and restores project while executor cannot create`() = testApplication {
        configureTestApp()

        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")

        val forbiddenCreate = client.post(ApiPaths.PROJECTS) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("Нельзя", "")))
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenCreate.status)

        val createdResponse = client.post(ApiPaths.PROJECTS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("Сайт клиента", "Первый этап")))
        }
        assertEquals(HttpStatusCode.Created, createdResponse.status)
        val created = json.decodeFromString<ProjectDto>(createdResponse.bodyAsText())
        assertEquals("Сайт клиента", created.name)
        assertEquals(1, created.memberCount)
        assertFalse(created.isArchived)

        val duplicate = client.post(ApiPaths.PROJECTS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("  сайт клиента  ", "")))
        }
        assertEquals(HttpStatusCode.Conflict, duplicate.status)
        assertEquals("CONFLICT", json.decodeFromString<ErrorResponse>(duplicate.bodyAsText()).code)

        val archiveResponse = client.patch("${ApiPaths.PROJECTS}/${created.id}") {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(UpdateProjectRequest(isArchived = true)))
        }
        assertEquals(HttpStatusCode.OK, archiveResponse.status)
        assertTrue(json.decodeFromString<ProjectDto>(archiveResponse.bodyAsText()).isArchived)

        val editArchived = client.patch("${ApiPaths.PROJECTS}/${created.id}") {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(UpdateProjectRequest(description = "В архиве нельзя")))
        }
        assertEquals(HttpStatusCode.BadRequest, editArchived.status)

        val restoreResponse = client.patch("${ApiPaths.PROJECTS}/${created.id}") {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(UpdateProjectRequest(isArchived = false)))
        }
        assertEquals(HttpStatusCode.OK, restoreResponse.status)
        assertFalse(json.decodeFromString<ProjectDto>(restoreResponse.bodyAsText()).isArchived)
    }

    @Test
    fun `owner manages project members and executor visibility follows membership`() = testApplication {
        val users = createSeededUsers()
        configureTestApp(users)

        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val adminToken = loginAs("admin@teamlink.test", "admin123")
        val executorId = checkNotNull(users.findByEmail("executor@teamlink.test")).id

        val createResp = client.post(ApiPaths.PROJECTS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("Мобильное приложение", "")))
        }
        val project = json.decodeFromString<ProjectDto>(createResp.bodyAsText())

        val beforeAddList = client.get(ApiPaths.PROJECTS) { bearerAuth(executorToken) }
        assertEquals(emptyList<ProjectDto>(), json.decodeFromString<List<ProjectDto>>(beforeAddList.bodyAsText()))

        val beforeAddMembers = client.get(ApiPaths.projectMembers(project.id)) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.Forbidden, beforeAddMembers.status)

        val addResponse = client.post("${ApiPaths.projectMembers(project.id)}/$executorId") {
            bearerAuth(managerToken)
        }
        assertEquals(HttpStatusCode.Created, addResponse.status)
        val addedMember = json.decodeFromString<ProjectMemberDto>(addResponse.bodyAsText())
        assertEquals(executorId, addedMember.userId)

        val afterAddList = client.get(ApiPaths.PROJECTS) { bearerAuth(executorToken) }
        val visibleProjects = json.decodeFromString<List<ProjectDto>>(afterAddList.bodyAsText())
        assertEquals(listOf(project.id), visibleProjects.map { it.id })
        assertEquals(2, visibleProjects.single().memberCount)

        val membersResponse = client.get(ApiPaths.projectMembers(project.id)) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.OK, membersResponse.status)
        assertEquals(2, json.decodeFromString<List<ProjectMemberDto>>(membersResponse.bodyAsText()).size)

        val adminList = client.get(ApiPaths.PROJECTS) { bearerAuth(adminToken) }
        assertEquals(listOf(project.id), json.decodeFromString<List<ProjectDto>>(adminList.bodyAsText()).map { it.id })

        val removeResponse = client.delete("${ApiPaths.projectMembers(project.id)}/$executorId") {
            bearerAuth(managerToken)
        }
        assertEquals(HttpStatusCode.NoContent, removeResponse.status)

        val afterRemoveMembers = client.get(ApiPaths.projectMembers(project.id)) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.Forbidden, afterRemoveMembers.status)
    }

    @Test
    fun `invalid path id returns 400 Bad Request`() = testApplication {
        configureTestApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")

        val badProjectId = client.get("${ApiPaths.PROJECTS}/abc/members") {
            bearerAuth(managerToken)
        }
        assertEquals(HttpStatusCode.BadRequest, badProjectId.status)
    }

    @Test
    fun `contacts endpoint returns active colleagues excluding self`() = testApplication {
        val users = createSeededUsers()
        val adminId = checkNotNull(users.findByEmail("admin@teamlink.test")).id
        users.update(adminId, UpdateUserData(isActive = false))
        configureTestApp(users)

        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val response = client.get(ApiPaths.CONTACTS) { bearerAuth(managerToken) }

        assertEquals(HttpStatusCode.OK, response.status)
        val contacts = json.decodeFromString<List<Contact>>(response.bodyAsText())
        assertEquals(listOf("executor@teamlink.test"), contacts.map { it.email })
    }

    private fun createSeededUsers(): InMemoryUserRepository {
        val repository = InMemoryUserRepository()
        DevUserSeeder(repository, BcryptPasswordHasher(cost = TEST_BCRYPT_COST)).seedIfEmpty()
        return repository
    }

    private fun ApplicationTestBuilder.configureTestApp(
        userRepository: InMemoryUserRepository = createSeededUsers(),
    ) {
        val projectRepository = InMemoryProjectRepository(userRepository)
        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = userRepository,
                    projectRepository = projectRepository,
                    discussions = DiscussionRepositories(
                        categories = InMemoryCategoryRepository(),
                        topics = InMemoryTopicRepository(userRepository),
                        comments = InMemoryCommentRepository(userRepository),
                    ),
                    messaging = MessagingDependencies(repository = InMemoryMessageRepository()),
                    notificationRepository = InMemoryNotificationRepository(),
                    passwordHasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST),
                ),
            )
        }
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private companion object {
        const val TEST_BCRYPT_COST = 4
    }
}
