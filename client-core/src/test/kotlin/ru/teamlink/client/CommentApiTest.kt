package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.EditComment
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress
import kotlin.time.Instant

class CommentApiTest {
    @Test
    fun `a missing read endpoint is optional but expired sessions must be handled`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/topics/3/comments/read") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val status = when (auth) {
                "Bearer old-server" -> HttpStatusCode.NotFound
                "Bearer expired" -> HttpStatusCode.Unauthorized
                else -> HttpStatusCode.Forbidden
            }
            exchange.sendResponseHeaders(status.value, -1L)
            exchange.close()
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val origin = "http://127.0.0.1:${server.address.port}"
                val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
                fun mark(token: String) = runBlocking {
                    client.topics(ClientSession(user, origin, token)).comments.markRead(3, 8)
                }
                mark("old-server")
                assertTrue(assertThrows(ProjectFailure::class.java) { mark("expired") }.expired)
                assertFalse(assertThrows(ProjectFailure::class.java) { mark("denied") }.expired)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `discussion uses bearer and editing changes only the body`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        val time = Instant.parse("2026-11-18T10:00:00Z")
        val file = Attachment(42, "план.txt", 1)
        val row = Comment(8, TopicAuthor(user.id, user.fullName), "План", time, files = listOf(file))
        val edited = row.copy(body = "Новый план", editedAt = time)
        val requests = mutableMapOf<String, String>()
        val replies = mapOf(
            "POST /api/v1/files" to """{"id":42}""",
            "POST /api/v1/topics/3/comments" to Json.encodeToString(row),
            "PATCH /api/v1/comments/8" to Json.encodeToString(edited),
            "GET /api/v1/topics/3/comments" to Json.encodeToString(listOf(edited)),
            "PATCH /api/v1/topics/3/comments/read" to "{}",
        )
        server.createContext("/") { exchange ->
            val key = "${exchange.requestMethod} ${exchange.requestURI}"
            val token = exchange.requestHeaders.getFirst("Authorization")
            requests[key] = exchange.requestBody.bufferedReader().use { it.readText() }
            val reply = replies[key]?.takeIf { token == "Bearer jwt" }
            val bytes = reply.orEmpty().toByteArray()
            val status = if (reply == null) HttpStatusCode.Forbidden else HttpStatusCode.OK
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status.value, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val session = ClientSession(user, "http://127.0.0.1:${server.address.port}", "jwt")
                val api = client.topics(session).comments
                runBlocking {
                    val files = listOf(PendingFile(file.name, "x".toByteArray()))
                    assertEquals(row, api.add(3, "  План ", files))
                    assertEquals(edited, api.edit(row.id, " Новый план "))
                    assertEquals(listOf(edited), api.list(3))
                    api.markRead(3, edited.id)
                }
                assertEquals(replies.keys.toList(), requests.keys.toList())
                assertEquals("""{"through":8}""", requests.getValue("PATCH /api/v1/topics/3/comments/read"))
                val post = requests.getValue("POST /api/v1/topics/3/comments")
                assertEquals(AddComment(row.body, listOf(file.id)), Json.decodeFromString<AddComment>(post))
                val patch = requests.getValue("PATCH /api/v1/comments/8")
                assertEquals(EditComment(edited.body), Json.decodeFromString<EditComment>(patch))
                val denied = assertThrows(ProjectFailure::class.java) { runBlocking { api.list(4) } }
                assertFalse(denied.expired)
            }
        } finally {
            server.stop(0)
        }
    }
}
