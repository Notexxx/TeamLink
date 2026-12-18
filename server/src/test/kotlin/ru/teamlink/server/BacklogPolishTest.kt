package ru.teamlink.server

import io.ktor.client.request.bearerAuth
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.auth.AuthService
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.discussions.InMemoryCategoryRepository
import ru.teamlink.server.discussions.InMemoryCommentRepository
import ru.teamlink.server.discussions.InMemoryTopicRepository
import ru.teamlink.server.messaging.InMemoryMessageRepository
import ru.teamlink.server.notifications.InMemoryNotificationRepository
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.api.project
import ru.teamlink.shared.api.readComments
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ReadComments
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.dto.TransferProject
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role

class BacklogPolishTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `temporary password must be changed, revokes old token, and unlocks profile editing`() = testApplication {
        configureApp()
        val adminToken = loginAs("admin@teamlink.test", "admin123")

        val createdResp = client.post(ApiPaths.USERS) {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateUserRequest("anna@teamlink.test", "Анна", "temp123", Role.EXECUTOR)))
        }
        assertEquals(HttpStatusCode.Created, createdResp.status)

        val firstToken = loginAs("anna@teamlink.test", "temp123")
        val initialMe = fetchMe(firstToken)
        assertTrue(initialMe.mustChangePassword)

        // До смены временного пароля редактирование профиля запрещено
        val blockedProfile = client.patch(ApiPaths.ME) {
            bearerAuth(firstToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ProfileChange("Анна Орлова", "Аналитик", false)))
        }
        assertEquals(HttpStatusCode.Forbidden, blockedProfile.status)

        // Неверный текущий пароль → 400
        val wrongPass = client.patch(ApiPaths.PASSWORD) {
            bearerAuth(firstToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(PasswordChange("wrong123", "newPass123")))
        }
        assertEquals(HttpStatusCode.BadRequest, wrongPass.status)

        // Успешная смена пароля → 204, старый токен отозван
        val changedPass = client.patch(ApiPaths.PASSWORD) {
            bearerAuth(firstToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(PasswordChange("temp123", "newPass123")))
        }
        assertEquals(HttpStatusCode.NoContent, changedPass.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.ME) { bearerAuth(firstToken) }.status)

        val freshToken = loginAs("anna@teamlink.test", "newPass123")
        assertFalse(fetchMe(freshToken).mustChangePassword)

        val updatedProfile = client.patch(ApiPaths.ME) {
            bearerAuth(freshToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ProfileChange("  Анна Орлова  ", "  Аналитик  ", false)))
        }
        assertEquals(HttpStatusCode.NoContent, updatedProfile.status)

        val savedMe = fetchMe(freshToken)
        assertEquals("Анна Орлова", savedMe.fullName)
        assertEquals("Аналитик", savedMe.position)
        assertFalse(savedMe.emailNotify)
    }

    @Test
    fun `admin unlocks temporary login lock and cannot demote self or active project owner`() = testApplication {
        val harness = configureApp()
        val adminToken = loginAs("admin@teamlink.test", "admin123")
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val adminId = checkNotNull(harness.users.findByEmail("admin@teamlink.test")).id
        val managerId = checkNotNull(harness.users.findByEmail("manager@teamlink.test")).id
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

        // 5 ошибок → блокировка, lockedUntil виден в GET /users
        repeat(AuthService.MAX_FAILED_LOGINS) {
            val failed = client.post(ApiPaths.LOGIN) {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(LoginRequest("executor@teamlink.test", "wrong-pass")))
            }
            assertEquals(HttpStatusCode.Unauthorized, failed.status)
        }
        val usersBefore = json.decodeFromString<List<UserDto>>(
            client.get(ApiPaths.USERS) { bearerAuth(adminToken) }.bodyAsText(),
        )
        assertNotNull(usersBefore.single { it.id == executorId }.lockedUntil)

        // Разблокировка админом
        val unlockedResp = client.patch(ApiPaths.user(executorId)) {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(UpdateUserRequest(unlock = true)))
        }
        assertEquals(HttpStatusCode.OK, unlockedResp.status)
        assertNull(json.decodeFromString<UserDto>(unlockedResp.bodyAsText()).lockedUntil)
        assertTrue(loginAs("executor@teamlink.test", "executor123").isNotBlank())

        // Самопонижение и пустой PATCH → 400
        assertEquals(
            HttpStatusCode.BadRequest,
            client.patch(ApiPaths.user(adminId)) {
                bearerAuth(adminToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(UpdateUserRequest(role = Role.EXECUTOR)))
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.patch(ApiPaths.user(executorId)) {
                bearerAuth(adminToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(UpdateUserRequest()))
            }.status,
        )

        // Понижение владельца проекта → 409 Conflict
        val projectResp = client.post(ApiPaths.PROJECTS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("Портал", "")))
        }
        assertEquals(HttpStatusCode.Created, projectResp.status)
        assertEquals(
            HttpStatusCode.Conflict,
            client.patch(ApiPaths.user(managerId)) {
                bearerAuth(adminToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(UpdateUserRequest(role = Role.EXECUTOR)))
            }.status,
        )
    }

    @Test
    fun `project transfer updates owner, enforces conflicts, notifies target, and allows demotion`() =
        testApplication {
            val harness = configureApp()
            val adminToken = loginAs("admin@teamlink.test", "admin123")
            val managerToken = loginAs("manager@teamlink.test", "manager123")
            val manager2Token = loginAs("manager2@teamlink.test", "manager2123")
            val managerId = checkNotNull(harness.users.findByEmail("manager@teamlink.test")).id
            val manager2Id = checkNotNull(harness.users.findByEmail("manager2@teamlink.test")).id
            val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

            val project = json.decodeFromString<ProjectDto>(
                client.post(ApiPaths.PROJECTS) {
                    bearerAuth(managerToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(CreateProjectRequest("CRM", "Описание")))
                }.bodyAsText(),
            )

            // scope=all только для ADMIN
            assertEquals(
                HttpStatusCode.Forbidden,
                client.get(ApiPaths.ALL_PROJECTS) { bearerAuth(managerToken) }.status,
            )
            val allForAdmin = json.decodeFromString<List<ProjectDto>>(
                client.get(ApiPaths.ALL_PROJECTS) { bearerAuth(adminToken) }.bodyAsText(),
            )
            assertEquals(listOf(project.id), allForAdmin.map { it.id })

            // Ошибки передачи: не админ → 403, исполнитель → 409, тот же владелец → 409, смешанный PATCH → 400
            verifyInvalidTransfers(project.id, adminToken, managerToken, managerId, manager2Id, executorId)

            // Передача второму менеджеру
            val transferredResp = patchTransfer(adminToken, project.id, manager2Id)
            assertEquals(HttpStatusCode.OK, transferredResp.status)
            val transferred = json.decodeFromString<ProjectDto>(transferredResp.bodyAsText())
            assertEquals(manager2Id, transferred.ownerId)
            assertEquals(project.memberCount + 1, transferred.memberCount)

            // Старый менеджер больше не владелец
            assertEquals(
                HttpStatusCode.Forbidden,
                client.patch(ApiPaths.project(project.id)) {
                    bearerAuth(managerToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(UpdateProjectRequest(description = "Старый владелец")))
                }.status,
            )

            // Новый владелец получил уведомление PROJECT_ASSIGNED
            val notices = json.decodeFromString<List<Notice>>(
                client.get(ApiPaths.NOTICES) { bearerAuth(manager2Token) }.bodyAsText(),
            )
            assertEquals(listOf(NotificationType.PROJECT_ASSIGNED), notices.map { it.type })

            // Теперь старого менеджера можно понизить до EXECUTOR, и его токен отзывается
            val demoted = client.patch(ApiPaths.user(managerId)) {
                bearerAuth(adminToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(UpdateUserRequest(role = Role.EXECUTOR)))
            }
            assertEquals(HttpStatusCode.OK, demoted.status)
            assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.ME) { bearerAuth(managerToken) }.status)
        }

    private suspend fun ApplicationTestBuilder.verifyInvalidTransfers(
        projectId: Long,
        adminToken: String,
        managerToken: String,
        managerId: Long,
        manager2Id: Long,
        executorId: Long,
    ) {
        assertEquals(HttpStatusCode.Forbidden, patchTransfer(managerToken, projectId, manager2Id).status)
        assertEquals(HttpStatusCode.Conflict, patchTransfer(adminToken, projectId, executorId).status)
        assertEquals(HttpStatusCode.Conflict, patchTransfer(adminToken, projectId, managerId).status)
        val mixed = client.patch(ApiPaths.project(projectId)) {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody("""{"ownerId":$manager2Id,"name":"Смешанный"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, mixed.status)
    }

    @Test
    fun `comment read marks advance monotonically and update ProjectDto unreadCommentCount`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val manager2Token = loginAs("manager2@teamlink.test", "manager2123")
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

        val project = json.decodeFromString<ProjectDto>(
            client.post(ApiPaths.PROJECTS) {
                bearerAuth(managerToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(CreateProjectRequest("Обсуждения", "")))
            }.bodyAsText(),
        )
        client.post(ApiPaths.member(project.id, executorId)) { bearerAuth(managerToken) }

        val topic = json.decodeFromString<Topic>(
            client.post(ApiPaths.topics(project.id)) {
                bearerAuth(managerToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(TopicDraft("План", "Старт", 1L)))
            }.bodyAsText(),
        )
        val c1 = postComment(managerToken, topic.id, "Первый от менеджера")
        val c2 = postComment(managerToken, topic.id, "Второй от менеджера")
        postComment(executorToken, topic.id, "Ответ исполнителя")

        // Свои комментарии не считаются непрочитанными
        assertEquals(2, fetchProjects(executorToken).single().unreadCommentCount)
        assertEquals(1, fetchProjects(managerToken).single().unreadCommentCount)

        // Валидация и права
        assertEquals(HttpStatusCode.BadRequest, patchReadComments(executorToken, topic.id, 0L).status)
        assertEquals(HttpStatusCode.Forbidden, patchReadComments(manager2Token, topic.id, c1.id).status)

        // Прочитали до c1 → осталось 1 непрочитанное (c2)
        assertEquals(HttpStatusCode.NoContent, patchReadComments(executorToken, topic.id, c1.id).status)
        assertEquals(1, fetchProjects(executorToken).single().unreadCommentCount)

        // Прочитали до c2 → 0 непрочитанных; откат назад на c1 не уменьшает отметку
        assertEquals(HttpStatusCode.NoContent, patchReadComments(executorToken, topic.id, c2.id).status)
        assertEquals(0, fetchProjects(executorToken).single().unreadCommentCount)
        assertEquals(HttpStatusCode.NoContent, patchReadComments(executorToken, topic.id, c1.id).status)
        assertEquals(0, fetchProjects(executorToken).single().unreadCommentCount)
    }

    private fun ApplicationTestBuilder.configureApp(): TestHarness {
        val hasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST)
        val users = InMemoryUserRepository()
        DevUserSeeder(users, hasher).seedIfEmpty()
        users.create(NewUserData("manager2@teamlink.test", "Второй Менеджер", hasher.hash("manager2123"), Role.MANAGER))

        val projects = InMemoryProjectRepository(users)
        val categories = InMemoryCategoryRepository()
        var topicsRef: InMemoryTopicRepository? = null
        val comments = InMemoryCommentRepository(
            userRepository = users,
            projectForTopic = { topicId -> topicsRef?.findById(topicId)?.projectId },
        )
        val topics = InMemoryTopicRepository(users, lastCommentTimestamp = comments::latestActivityForTopic)
        topicsRef = topics

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    projectRepository = projects,
                    discussions = DiscussionRepositories(categories, topics, comments),
                    messaging = MessagingDependencies(repository = InMemoryMessageRepository()),
                    notificationRepository = InMemoryNotificationRepository(),
                    passwordHasher = hasher,
                ),
            )
        }
        return TestHarness(users)
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private suspend fun ApplicationTestBuilder.fetchMe(token: String): CurrentUser {
        val response = client.get(ApiPaths.ME) { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString(response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.fetchProjects(token: String): List<ProjectDto> {
        val response = client.get(ApiPaths.PROJECTS) { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString(response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.patchTransfer(token: String, projectId: Long, ownerId: Long) =
        client.patch(ApiPaths.project(projectId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TransferProject(ownerId)))
        }

    private suspend fun ApplicationTestBuilder.postComment(token: String, topicId: Long, body: String): Comment {
        val response = client.post(ApiPaths.comments(topicId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(AddComment(body, emptyList())))
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return json.decodeFromString(response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.patchReadComments(token: String, topicId: Long, through: Long) =
        client.patch(ApiPaths.readComments(topicId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ReadComments(through)))
        }

    private data class TestHarness(val users: InMemoryUserRepository)

    private companion object {
        const val TEST_BCRYPT_COST = 4
    }
}
