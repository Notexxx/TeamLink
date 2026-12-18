package ru.teamlink.server.notifications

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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.MarkNotices
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.model.NotificationType
import java.time.OffsetDateTime
import java.time.ZoneOffset

class NotificationRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `unauthenticated notification routes return 401`() = testApplication {
        configureApp()

        assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.NOTICES).status)
        assertEquals(HttpStatusCode.Unauthorized, client.patch(ApiPaths.NOTICES).status)
    }

    @Test
    fun `list and patch mark notifications read only for owner`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val managerId = checkNotNull(harness.users.findByEmail("manager@teamlink.test")).id
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

        val created = harness.notificationRepo.createBatch(
            listOf(
                NewNotificationData(
                    userId = executorId,
                    type = NotificationType.MAIL_RECEIVED,
                    payload = NotificationPayload("Новое письмо", Destination(ResultKind.MAIL, 7L)),
                    createdAt = OffsetDateTime.now(ZoneOffset.UTC),
                ),
                NewNotificationData(
                    userId = managerId,
                    type = NotificationType.MESSAGE_RECEIVED,
                    payload = NotificationPayload(
                        text = "Личное сообщение",
                        target = Destination(ResultKind.MESSAGE, 3L, peerId = executorId),
                    ),
                    createdAt = OffsetDateTime.now(ZoneOffset.UTC),
                ),
            ),
        )
        val executorNoticeId = created[0].id
        val managerNoticeId = created[1].id

        val badPatch = client.patch(ApiPaths.NOTICES) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(MarkNotices(emptySet())))
        }
        assertEquals(HttpStatusCode.BadRequest, badPatch.status)

        val listBefore = client.get(ApiPaths.NOTICES) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.OK, listBefore.status)
        val itemsBefore = json.decodeFromString<List<Notice>>(listBefore.bodyAsText())
        assertEquals(listOf(executorNoticeId), itemsBefore.map { it.id })
        assertFalse(itemsBefore.single().read)

        val markResponse = client.patch(ApiPaths.NOTICES) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(MarkNotices(setOf(executorNoticeId, managerNoticeId))))
        }
        assertEquals(HttpStatusCode.NoContent, markResponse.status)

        val executorAfter = json.decodeFromString<List<Notice>>(
            client.get(ApiPaths.NOTICES) { bearerAuth(executorToken) }.bodyAsText(),
        )
        assertTrue(executorAfter.single().read)

        val managerAfter = json.decodeFromString<List<Notice>>(
            client.get(ApiPaths.NOTICES) { bearerAuth(managerToken) }.bodyAsText(),
        )
        assertFalse(managerAfter.single().read)
    }

    private fun ApplicationTestBuilder.configureApp(): TestHarness {
        val users = InMemoryUserRepository()
        DevUserSeeder(users, BcryptPasswordHasher(cost = TEST_BCRYPT_COST)).seedIfEmpty()
        val projects = InMemoryProjectRepository(users)
        val notificationRepo = InMemoryNotificationRepository()

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    projectRepository = projects,
                    notificationRepository = notificationRepo,
                    passwordHasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST),
                ),
            )
        }
        return TestHarness(users, notificationRepo)
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private data class TestHarness(
        val users: InMemoryUserRepository,
        val notificationRepo: InMemoryNotificationRepository,
    )

    private companion object {
        const val TEST_BCRYPT_COST = 4
    }
}
