package ru.teamlink.server.mail

import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.teamlink.server.FileDependencies
import ru.teamlink.server.MailDependencies
import ru.teamlink.server.MessagingDependencies
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.auth.UpdateUserData
import ru.teamlink.server.files.InMemoryFileRepository
import ru.teamlink.server.files.LocalFileStorage
import ru.teamlink.server.messaging.InMemoryMessageRepository
import ru.teamlink.server.messaging.RealtimeEvent
import ru.teamlink.server.messaging.RealtimeHub
import ru.teamlink.server.notifications.InMemoryNotificationRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.api.file
import ru.teamlink.shared.api.files
import ru.teamlink.shared.dto.Letter
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.SendLetter
import ru.teamlink.shared.dto.UploadedFile
import ru.teamlink.shared.model.Role
import java.nio.file.Path

class MailRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `unauthenticated mail endpoints return 401`() = testApplication {
        configureApp()

        assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.folder(sent = false)).status)
        assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.folder(sent = true)).status)
        assertEquals(HttpStatusCode.Unauthorized, client.post(ApiPaths.MAIL).status)
        assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.letter(1L)).status)
    }

    @Test
    fun `invalid ids, invalid payloads, and unavailable recipients return expected error codes`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val deactivated = harness.users.create(
            NewUserData("inactive@teamlink.test", "Отключённый", "hash", Role.EXECUTOR),
        )
        harness.users.update(deactivated.id, UpdateUserData(isActive = false))

        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("${ApiPaths.MAIL}/abc") { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("${ApiPaths.MAIL}/0") { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.get(ApiPaths.letter(MISSING_LETTER_ID)) { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            postLetter(managerToken, SendLetter(emptySet(), "Тема", "Текст", emptyList())).status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            postLetter(managerToken, SendLetter(setOf(MISSING_USER_ID), "Тема", "Текст", emptyList())).status,
        )
        assertEquals(
            HttpStatusCode.Conflict,
            postLetter(managerToken, SendLetter(setOf(deactivated.id), "Тема", "Текст", emptyList())).status,
        )
    }

    @Test
    fun `end-to-end mail covers attachment upload, WS push, SMTP filter, read flags, and ADMIN privacy`() =
        testApplication {
            val harness = configureApp()
            val adminToken = loginAs("admin@teamlink.test", "admin123")
            val managerToken = loginAs("manager@teamlink.test", "manager123")
            val executorToken = loginAs("executor@teamlink.test", "executor123")
            val silentToken = loginAs("silent@teamlink.test", "silent123")

            val managerId = checkNotNull(harness.users.findByEmail("manager@teamlink.test")).id
            val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id
            val silentId = checkNotNull(harness.users.findByEmail("silent@teamlink.test")).id

            val uploadedId = uploadTextFile(managerToken, "план.txt", "Содержимое файла")
            val wsClient = createClient { install(WebSockets) }
            val executorWs = wsClient.webSocketSession("${ApiPaths.WS}?token=${executorToken.encodeURLParameter()}")
            try {
                awaitCondition { executorId in harness.hub.onlineUserIds() }

                val sendResponse = postLetter(
                    managerToken,
                    SendLetter(
                        recipientIds = setOf(executorId, silentId),
                        subject = "Отчёт по спринту",
                        body = "Приложил файл с планом.",
                        fileIds = listOf(uploadedId),
                    ),
                )
                assertEquals(HttpStatusCode.Created, sendResponse.status)
                val created = json.decodeFromString<Letter>(sendResponse.bodyAsText())
                assertTrue(created.read)
                assertEquals(listOf(uploadedId), created.files.map { it.id })

                assertEquals(RealtimeEvent.NOTIFICATION_NEW, receiveEvent(json, executorWs).type)
                val expectedEvent = RealtimeEvent(
                    type = RealtimeEvent.MAIL_NEW,
                    userId = managerId,
                    letterId = created.id,
                )
                assertEquals(expectedEvent, receiveEvent(json, executorWs))
                assertEquals(listOf("executor@teamlink.test"), harness.emails.map { it.to })

                val sentFolder = fetchFolder(managerToken, sent = true)
                assertEquals(listOf(created.id), sentFolder.map { it.id })
                assertTrue(sentFolder.single().read)

                assertFalse(fetchFolder(executorToken, sent = false).single().read)
                assertFalse(fetchFolder(silentToken, sent = false).single().read)

                verifyReadAndPrivacy(
                    letterId = created.id,
                    fileId = uploadedId,
                    tokens = PrivacyTokens(adminToken, managerToken, executorToken, silentToken),
                )

                val reuseAttachment = postLetter(
                    managerToken,
                    SendLetter(setOf(executorId), "Повтор", "Текст", listOf(uploadedId)),
                )
                assertEquals(HttpStatusCode.Conflict, reuseAttachment.status)
            } finally {
                executorWs.close()
            }
        }

    private suspend fun ApplicationTestBuilder.verifyReadAndPrivacy(
        letterId: Long,
        fileId: Long,
        tokens: PrivacyTokens,
    ) {
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get(ApiPaths.letter(letterId)) { bearerAuth(tokens.admin) }.status,
        )
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get(ApiPaths.file(fileId)) { bearerAuth(tokens.admin) }.status,
        )

        val openedResponse = client.get(ApiPaths.letter(letterId)) { bearerAuth(tokens.executor) }
        assertEquals(HttpStatusCode.OK, openedResponse.status)
        assertTrue(json.decodeFromString<Letter>(openedResponse.bodyAsText()).read)
        assertTrue(fetchFolder(tokens.executor, sent = false).single().read)
        assertFalse(fetchFolder(tokens.silent, sent = false).single().read)

        val executorDownload = client.get(ApiPaths.file(fileId)) { bearerAuth(tokens.executor) }
        assertEquals(HttpStatusCode.OK, executorDownload.status)
        assertEquals("Содержимое файла", executorDownload.bodyAsText())

        val senderDownload = client.get(ApiPaths.file(fileId)) { bearerAuth(tokens.manager) }
        assertEquals(HttpStatusCode.OK, senderDownload.status)
    }

    private fun ApplicationTestBuilder.configureApp(): TestHarness {
        val hasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST)
        val users = InMemoryUserRepository()
        DevUserSeeder(users, hasher).seedIfEmpty()
        val silent = users.create(
            NewUserData("silent@teamlink.test", "Без E-mail", hasher.hash("silent123"), Role.EXECUTOR),
        )
        users.update(silent.id, UpdateUserData(emailNotify = false))

        val fileRepo = InMemoryFileRepository()
        val mailRepo = InMemoryMailRepository(users, fileRepo)
        val hub = RealtimeHub()
        val emails = mutableListOf<OutgoingEmail>()

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    files = FileDependencies(repository = fileRepo, storage = LocalFileStorage(tempDir)),
                    messaging = MessagingDependencies(repository = InMemoryMessageRepository(), realtimeHub = hub),
                    mail = MailDependencies(repository = mailRepo, emailSender = EmailSender { emails += it }),
                    notificationRepository = InMemoryNotificationRepository(),
                    passwordHasher = hasher,
                ),
            )
        }
        return TestHarness(users, hub, emails)
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private suspend fun ApplicationTestBuilder.uploadTextFile(
        token: String,
        fileName: String,
        content: String,
    ): Long {
        val response = client.post(ApiPaths.files) {
            bearerAuth(token)
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            key = "file",
                            value = content.toByteArray(),
                            headers = Headers.build {
                                append(HttpHeaders.ContentType, ContentType.Text.Plain.toString())
                                append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                            },
                        )
                    },
                ),
            )
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return json.decodeFromString<UploadedFile>(response.bodyAsText()).id
    }

    private suspend fun ApplicationTestBuilder.postLetter(token: String, payload: SendLetter) =
        client.post(ApiPaths.MAIL) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(payload))
        }

    private suspend fun ApplicationTestBuilder.fetchFolder(token: String, sent: Boolean): List<Letter> {
        val response = client.get(ApiPaths.folder(sent)) { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString(response.bodyAsText())
    }

    private data class PrivacyTokens(
        val admin: String,
        val manager: String,
        val executor: String,
        val silent: String,
    )

    private data class TestHarness(
        val users: InMemoryUserRepository,
        val hub: RealtimeHub,
        val emails: MutableList<OutgoingEmail>,
    )

    private companion object {
        const val TEST_BCRYPT_COST = 4
        const val MISSING_LETTER_ID = 999L
        const val MISSING_USER_ID = 999L
    }
}

private const val WS_TIMEOUT_MS = 5_000L
private const val POLL_DELAY_MS = 20L

private suspend fun receiveEvent(json: Json, session: io.ktor.websocket.WebSocketSession): RealtimeEvent =
    withTimeout(WS_TIMEOUT_MS) {
        val frame = session.incoming.receive() as Frame.Text
        json.decodeFromString<RealtimeEvent>(frame.readText())
    }

private suspend fun awaitCondition(condition: () -> Boolean) {
    withTimeout(WS_TIMEOUT_MS) {
        while (!condition()) {
            delay(POLL_DELAY_MS)
        }
    }
}
