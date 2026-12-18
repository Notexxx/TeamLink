package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.model.Role
import java.io.IOException
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.time.Instant

class ChatTest {
    private val manager = CurrentUser(1, "Менеджер", Role.MANAGER)
    private val executor = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
    private val client = TestApiClient()
    private val sending = client.chat(ClientSession(manager, LOCAL, "manager@teamlink.test"))
    private val receiving = client.chat(ClientSession(executor, LOCAL, "executor@teamlink.test"))

    @Test
    fun `lost acknowledgement preserves UUID and retry creates a single message`() = runBlocking {
        val sent = mutableListOf<String>()
        val network = object : ChatApi by sending {
            override suspend fun send(message: OutgoingMessage): Message {
                sent += message.clientId
                val result = sending.send(message)
                if (sent.size == 1) throw IOException()
                return result
            }
        }
        val draft = ChatDraft(2)
        draft.edit("Привет")
        assertThrows(IOException::class.java) { runBlocking { draft.submit(network) } }
        assertTrue(draft.retry)
        draft.submit(network)
        assertFalse(draft.retry)
        assertEquals("", draft.text)
        assertEquals(UUID.fromString(sent.first()).toString(), sent.last())
        assertEquals("Привет", receiving.history(1).single().body)
        assertTrue(receiving.history(3).isEmpty())
    }

    @Test
    fun `history catches up across multiple pages and never mixes contacts`() = runBlocking {
        val history = ChatHistory(receiving, 2, 1)
        repeat(HISTORY_PAGE + 1) { sending.send(OutgoingMessage(2, "Начало $it", "a$it")) }
        history.refresh()
        assertTrue(history.more)
        assertEquals(HISTORY_PAGE, history.messages.size)
        history.loadMore()
        assertFalse(history.more)
        sending.send(OutgoingMessage(3, "Другой диалог", "other"))
        repeat(HISTORY_PAGE * 2 + 1) { sending.send(OutgoingMessage(2, "После $it", "b$it")) }
        history.refresh()
        history.refresh()
        val rows = history.messages
        assertEquals(HISTORY_PAGE * 3 + 2, rows.size)
        assertEquals(rows, rows.distinctBy { it.id }.sortedBy { it.id })
        assertTrue(rows.all { it.belongsTo(1, 2) })
    }

    @Test
    fun `reject messages from a different conversation`() {
        val broken = object : ChatApi by receiving {
            override suspend fun history(peer: Long, before: Long?) =
                listOf(Message(1, 3, 2, "Другое", Instant.fromEpochSeconds(0)))
        }
        val history = ChatHistory(broken, 2, 1)
        assertThrows(ChatFailure::class.java) { runBlocking { history.refresh() } }
        assertTrue(history.messages.isEmpty())
    }

    @Test
    fun `REST uses bearer and serializes client_id`() = runBlocking {
        val contact = Contact(2, "Исполнитель", "executor@teamlink.test")
        val row = Message(10, 1, 2, "Привет", Instant.fromEpochSeconds(0))
        val id = UUID.randomUUID().toString()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val method = exchange.requestMethod
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests += "$method ${exchange.requestURI} $auth $body".trim()
            val json = when {
                method == "POST" -> Json.encodeToString(row)
                exchange.requestURI.path.endsWith("contacts") -> Json.encodeToString(listOf(contact))
                else -> Json.encodeToString(listOf(row))
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (method == "POST") CREATED else OK, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        try {
            KtorApiClient().use { real ->
                val chat = real.chat(ClientSession(manager, "$LOCAL:${server.address.port}", "jwt"))
                assertEquals(listOf(contact), chat.contacts())
                assertEquals(listOf(row), chat.history(2, 12))
                assertEquals(row, chat.send(OutgoingMessage(2, row.body, id)))
                val body = """{"recipientId":2,"body":"Привет","client_id":"$id"}"""
                assertEquals(
                    listOf(
                        "GET /api/v1/contacts Bearer jwt",
                        "GET /api/v1/messages?with=2&limit=$HISTORY_PAGE&before=12 Bearer jwt",
                        "POST /api/v1/messages Bearer jwt $body",
                    ),
                    requests,
                )
            }
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val LOCAL = "http://127.0.0.1"
        const val OK = 200
        const val CREATED = 201
    }
}
