package ru.teamlink.server.messaging

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSocketException
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.MessagingDependencies
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.model.Role
import java.util.UUID

class MessageRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `unauthenticated REST and WebSocket requests return 401`() = testApplication {
        configureApp()
        val wsClient = createClient { install(WebSockets) }

        assertEquals(HttpStatusCode.Unauthorized, client.get("${ApiPaths.MESSAGES}?with=1").status)
        assertEquals(HttpStatusCode.Unauthorized, client.post(ApiPaths.MESSAGES).status)
        assertWsUnauthorized(wsClient, ApiPaths.WS)
        assertWsUnauthorized(wsClient, "${ApiPaths.WS}?token=invalid-jwt")
    }

    @Test
    fun `invalid query parameters and message payload return 400`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

        assertEquals(
            HttpStatusCode.BadRequest,
            client.get(ApiPaths.MESSAGES) { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("${ApiPaths.MESSAGES}?with=abc") { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("${ApiPaths.MESSAGES}?with=$executorId&limit=0") { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("${ApiPaths.MESSAGES}?with=$executorId&before=-5") { bearerAuth(managerToken) }.status,
        )

        val badClientId = client.post(ApiPaths.MESSAGES) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(OutgoingMessage(executorId, "Привет", "not-uuid")))
        }
        assertEquals(HttpStatusCode.BadRequest, badClientId.status)
    }

    @Test
    fun `end-to-end chat delivers live WebSocket events, presence, idempotency, pagination, and read receipts`() =
        testApplication {
            val harness = configureApp()
            val managerToken = loginAs("manager@teamlink.test", "manager123")
            val executorToken = loginAs("executor@teamlink.test", "executor123")
            val managerId = checkNotNull(harness.users.findByEmail("manager@teamlink.test")).id
            val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id
            val thirdId = checkNotNull(harness.users.findByEmail("third@teamlink.test")).id

            val wsClient = createClient { install(WebSockets) }
            val executorWs = wsClient.webSocketSession("${ApiPaths.WS}?token=${executorToken.encodeURLParameter()}")
            try {
                awaitCondition { executorId in harness.hub.onlineUserIds() }

                // Исполнитель подключён по WS -> в контактах менеджера online = true
                val contactsOnline = fetchContacts(managerToken)
                assertTrue(contactsOnline.single { it.id == executorId }.online)
                assertFalse(contactsOnline.single { it.id == thirdId }.online)

                // Отправка сообщения создаёт запись (201) и пушит message.new по WS
                val clientId = UUID.randomUUID().toString()
                val payload = OutgoingMessage(executorId, "Привет в реальном времени", clientId)
                val firstPost = postMessage(managerToken, payload)
                assertEquals(HttpStatusCode.Created, firstPost.status)
                val created = json.decodeFromString<Message>(firstPost.bodyAsText())

                val wsNewEvent = receiveEvent(executorWs)
                assertEquals(RealtimeEvent.MESSAGE_NEW, wsNewEvent.type)
                assertEquals(created.id, wsNewEvent.messageId)
                assertEquals(managerId, wsNewEvent.peerId)

                // Повторная отправка с тем же client_id не создаёт дубль (200 OK)
                val retryPost = postMessage(managerToken, payload)
                assertEquals(HttpStatusCode.OK, retryPost.status)
                assertEquals(created, json.decodeFromString<Message>(retryPost.bodyAsText()))

                // Подключаем WS менеджера и проверяем отметку прочтения через live-событие message.read
                val managerWs = wsClient.webSocketSession("${ApiPaths.WS}?token=${managerToken.encodeURLParameter()}")
                try {
                    val presenceEvent = receiveEvent(executorWs)
                    assertEquals(RealtimeEvent.PRESENCE, presenceEvent.type)
                    assertEquals(managerId, presenceEvent.userId)
                    assertEquals(true, presenceEvent.online)

                    val executorHistory = fetchHistory(executorToken, managerId)
                    assertEquals(listOf(created.id), executorHistory.map { it.id })

                    val readEvent = receiveEvent(managerWs)
                    assertEquals(RealtimeEvent.MESSAGE_READ, readEvent.type)
                    assertEquals(executorId, readEvent.peerId)

                    val managerHistory = fetchHistory(managerToken, executorId)
                    assertTrue(managerHistory.single().read)
                } finally {
                    managerWs.close()
                }

                // Пагинация с before и изоляция чужого диалога
                val secondMsg = json.decodeFromString<Message>(
                    postMessage(managerToken, OutgoingMessage(executorId, "Второе", UUID.randomUUID().toString()))
                        .bodyAsText(),
                )
                postMessage(managerToken, OutgoingMessage(thirdId, "Сообщение третьему", UUID.randomUUID().toString()))

                val pageBefore = fetchHistory(executorToken, managerId, limit = 1, before = secondMsg.id)
                assertEquals(listOf(created.id), pageBefore.map { it.id })
            } finally {
                executorWs.close()
            }

            // После закрытия WS ждём завершения unregister и проверяем online = false
            awaitCondition { harness.hub.onlineUserIds().isEmpty() }
            val contactsAfterClose = fetchContacts(managerToken)
            assertFalse(contactsAfterClose.single { it.id == executorId }.online)
        }

    @Test
    fun `deactivating user revokes WebSocket access and drops active online status`() = testApplication {
        val harness = configureApp()
        val adminToken = loginAs("admin@teamlink.test", "admin123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

        val wsClient = createClient { install(WebSockets) }
        val ws = wsClient.webSocketSession("${ApiPaths.WS}?token=${executorToken.encodeURLParameter()}")
        try {
            awaitCondition { executorId in harness.hub.onlineUserIds() }

            val deactivate = client.patch(ApiPaths.user(executorId)) {
                bearerAuth(adminToken)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(UpdateUserRequest(isActive = false)))
            }
            assertEquals(HttpStatusCode.OK, deactivate.status)
            assertFalse(executorId in harness.hub.onlineUserIds())

            val wsPath = "${ApiPaths.WS}?token=${executorToken.encodeURLParameter()}"
            assertWsUnauthorized(wsClient, wsPath)
        } finally {
            runCatching { ws.close() }
        }
    }

    private fun ApplicationTestBuilder.configureApp(): TestHarness {
        val hasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST)
        val users = InMemoryUserRepository()
        DevUserSeeder(users, hasher).seedIfEmpty()
        users.create(NewUserData("third@teamlink.test", "Третий Сотрудник", hasher.hash("third123"), Role.EXECUTOR))

        val messageRepo = InMemoryMessageRepository()
        val hub = RealtimeHub()

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    messaging = MessagingDependencies(repository = messageRepo, realtimeHub = hub),
                    passwordHasher = hasher,
                ),
            )
        }
        return TestHarness(users, hub)
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private suspend fun ApplicationTestBuilder.fetchContacts(token: String): List<Contact> {
        val response = client.get(ApiPaths.CONTACTS) { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString(response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.postMessage(token: String, payload: OutgoingMessage) =
        client.post(ApiPaths.MESSAGES) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(payload))
        }

    private suspend fun ApplicationTestBuilder.fetchHistory(
        token: String,
        peerId: Long,
        limit: Int = MessageService.DEFAULT_LIMIT,
        before: Long? = null,
    ): List<Message> {
        val suffix = if (before != null) "&before=$before" else ""
        val response = client.get("${ApiPaths.MESSAGES}?with=$peerId&limit=$limit$suffix") {
            bearerAuth(token)
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString(response.bodyAsText())
    }

    private suspend fun receiveEvent(session: io.ktor.websocket.WebSocketSession): RealtimeEvent =
        withTimeout(WS_EVENT_TIMEOUT_MS) {
            val frame = session.incoming.receive() as Frame.Text
            json.decodeFromString<RealtimeEvent>(frame.readText())
        }

    private data class TestHarness(
        val users: InMemoryUserRepository,
        val hub: RealtimeHub,
    )

    private companion object {
        const val TEST_BCRYPT_COST = 4
    }
}

private const val WS_EVENT_TIMEOUT_MS = 5_000L
private const val POLL_DELAY_MS = 20L

private suspend fun assertWsUnauthorized(wsClient: HttpClient, path: String) {
    val error = runCatching { wsClient.webSocketSession(path).close() }.exceptionOrNull()
    assertTrue(
        error is WebSocketException || error is IllegalStateException,
        "Expected WebSocket handshake rejection, got: $error",
    )
}

private suspend fun awaitCondition(condition: () -> Boolean) {
    withTimeout(WS_EVENT_TIMEOUT_MS) {
        while (!condition()) {
            kotlinx.coroutines.delay(POLL_DELAY_MS)
        }
    }
}
