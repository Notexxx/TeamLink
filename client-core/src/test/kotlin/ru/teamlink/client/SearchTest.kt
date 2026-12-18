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
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SearchHit
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.UUID

class SearchTest {
    @Test
    fun `search accepts two to two hundred characters after trimming`() = runBlocking {
        val member = ClientSession(CurrentUser(2, "Исполнитель", Role.EXECUTOR), "", "executor@teamlink.test")
        val search = TestApiClient().search
        val limit = "я".repeat(200)
        for (invalid in listOf(" ", " я ", " $limit! ")) {
            val failure = assertThrows(ProjectFailure::class.java) { runBlocking { search.find(member, invalid) } }
            assertEquals(searchHint(invalid), failure.reason)
        }
        search.find(member, " яя ")
        assertTrue(search.find(member, " $limit ").isEmpty())
    }

    @Test
    fun `server search encodes the query and preserves comment coordinates`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val text = "план + макет & отчёт"
        val target = Destination(ResultKind.COMMENT, 8, projectId = 3, topicId = 7)
        val hits = listOf(SearchHit(target, "Итоги", text))
        val queries = mutableListOf<String>()
        server.createContext("/api/v1/search") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val query = URLDecoder.decode(exchange.requestURI.rawQuery, Charsets.UTF_8)
            queries += query
            val ok = exchange.requestMethod == "GET" && auth == "Bearer jwt" && query == "q=$text"
            val status = if (ok) HttpStatusCode.OK else HttpStatusCode.Unauthorized
            val bytes = Json.encodeToString(hits).toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status.value, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val origin = "http://127.0.0.1:${server.address.port}"
                val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
                val member = ClientSession(user, origin, "jwt")
                assertThrows(ProjectFailure::class.java) {
                    runBlocking { client.search.find(member, "я".repeat(201)) }
                }
                assertEquals(hits, runBlocking { client.search.find(member, " $text ") })
                assertEquals(listOf("q=$text"), queries)
                val failure = assertThrows(ProjectFailure::class.java) {
                    runBlocking { client.search.find(ClientSession(user, origin, "invalid"), text) }
                }
                assertTrue(failure.expired)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search finds messages files mail and topics only while the recipient has access`() = runBlocking {
        val client = TestApiClient()
        val manager = ClientSession(CurrentUser(1, "Менеджер", Role.MANAGER), "", "manager@teamlink.test")
        val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        val member = ClientSession(user, "", "executor@teamlink.test")
        val other = ClientSession(CurrentUser(3, "Администратор", Role.ADMIN), "", "admin@teamlink.test")
        val topics = client.topics(manager)
        val topic = topics.list(1).first()
        val file = PendingFile("макет.txt", byteArrayOf(1))
        topics.comments.add(topic.id, "Файл", listOf(file))
        client.mail(manager).post(MailDraft(setOf(2L), "Макет", "Обновление", emptyList()))
        client.chat(manager).send(OutgoingMessage(2, "Макет", UUID.randomUUID().toString()))
        val hits = client.search.find(member, "макет")
        val expected = setOf(ResultKind.TOPIC, ResultKind.MESSAGE, ResultKind.COMMENT, ResultKind.MAIL)
        assertEquals(expected, hits.map { it.target.kind }.toSet())
        assertTrue(client.search.find(other, "макет").isEmpty())
        client.projects(manager).setMember(1, user.id, false)
        val current = client.search.find(member, "макет")
        assertFalse(current.any { it.target.projectId == 1L })
        assertTrue(current.any { it.target.kind == ResultKind.MAIL })
    }
}
