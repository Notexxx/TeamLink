package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress
import kotlin.time.Instant

class NoticeApiTest {
    private val target = Destination(ResultKind.COMMENT, 9, projectId = 2, topicId = 5)
    private val comment = Notice(1, NotificationType.COMMENT_ADDED, "Ответ", Instant.fromEpochSeconds(1), target)

    @Test
    fun `notifications require a session and only selected ids are marked read`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val rows = listOf(comment, comment.copy(id = 2))
        server.createContext("/api/v1/notifications") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            val status = when {
                auth != "Bearer jwt" -> HttpStatusCode.Unauthorized
                exchange.requestMethod == "GET" -> HttpStatusCode.OK
                exchange.requestMethod == "PATCH" && body == """{"ids":[2]}""" -> HttpStatusCode.NoContent
                else -> HttpStatusCode.BadRequest
            }
            val data = if (status == HttpStatusCode.OK) Json.encodeToString(rows).toByteArray() else null
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status.value, data?.size?.toLong() ?: -1L)
            exchange.responseBody.use { if (data != null) it.write(data) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val origin = "http://127.0.0.1:${server.address.port}"
                val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
                val session = ClientSession(user, origin, "jwt")
                val expired = ClientSession(user, origin, "expired")
                val api = client.notices
                assertEquals(rows, runBlocking { api.list(session) })
                runBlocking { api.mark(session, setOf(2L)) }
                assertTrue(assertThrows(ProjectFailure::class.java) { runBlocking { api.list(expired) } }.expired)
                val failure = assertThrows(ProjectFailure::class.java) { runBlocking { api.mark(expired, setOf(2L)) } }
                assertTrue(failure.expired)
            }
        } finally {
            server.stop(0)
        }
    }
}
