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
import ru.teamlink.shared.dto.SendLetter
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress

class MailTest {
    private val client = TestApiClient()
    private val sender = mailbox(1, "Менеджер", Role.MANAGER)
    private val first = mailbox(2, "Исполнитель", Role.EXECUTOR)
    private val second = mailbox(3, "Администратор", Role.ADMIN)
    private val file = PendingFile("план.txt", "Файл".toByteArray())
    private val draft = MailDraft(setOf(2L, 3L), "Заголовок", "Текст", listOf(file))

    @Test
    fun `mail uses authenticated folder and letter routes and sends recipient and attachment ids`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        val sent = sender.post(draft)
        var received = ""
        server.createContext("/") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            requests += "${exchange.requestMethod} ${exchange.requestURI} $auth"
            val response = when (exchange.requestURI.path) {
                "/api/v1/files" -> {
                    exchange.requestBody.use { it.readBytes() }
                    """{"id":42}"""
                }

                "/api/v1/mail" -> {
                    received = exchange.requestBody.bufferedReader().use { it.readText() }
                    Json.encodeToString(sent)
                }

                "/api/v1/mail/inbox" -> "[]"

                "/api/v1/mail/sent" -> Json.encodeToString(listOf(sent))

                else -> Json.encodeToString(sent)
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(HttpStatusCode.OK.value, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            KtorApiClient().use { api ->
                val user = CurrentUser(1, "Менеджер", Role.MANAGER)
                val mail = api.mail(ClientSession(user, "http://127.0.0.1:${server.address.port}", "jwt"))
                assertThrows(ProjectFailure::class.java) {
                    runBlocking { mail.post(draft.copy(body = "я".repeat(50_001))) }
                }
                assertTrue(requests.isEmpty())
                assertEquals(sent, mail.post(draft))
                assertTrue(mail.mail(false).isEmpty())
                assertEquals(listOf(sent), mail.mail(true))
                assertEquals(sent, mail.letter(sent.id))
            }
            val expected = SendLetter(draft.recipients, draft.subject, draft.body, listOf(42L))
            assertEquals(expected, Json.decodeFromString<SendLetter>(received))
            val paths = listOf("POST files", "POST mail", "GET mail/inbox", "GET mail/sent", "GET mail/${sent.id}")
            assertEquals(paths.map { it.replace(" ", " /api/v1/") + " Bearer jwt" }, requests)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `oversized mail keeps attachments and can be sent after trimming to the limit`() = runBlocking {
        val box = Mailbox()
        val limit = "я".repeat(50_000)
        val invalid = draft.copy(body = " $limit! ")
        box.compose(invalid)
        val editor = checkNotNull(box.editor)
        val failure = assertThrows(ProjectFailure::class.java) { runBlocking { box.send(sender, editor, 1) } }
        assertEquals(invalid.lengthError, failure.reason)
        assertTrue(failure.reason.contains("50000"))
        assertEquals(invalid, box.drafts.single().draft)
        editor.draft = invalid.copy(body = " $limit\n")
        box.send(sender, editor, 1)
        val sent = first.mail(false).single()
        assertEquals(limit, sent.body)
        assertEquals(file.name, sent.files.single().name)
        assertTrue(box.drafts.isEmpty())
    }

    @Test
    fun `mail supports reply all with independent read flags`() = runBlocking {
        val sent = sender.post(draft)
        assertEquals(sent, sender.mail(true).single())
        assertFalse(first.mail(false).single().read)
        val opened = first.letter(sent.id)
        assertTrue(first.mail(false).single().read)
        assertFalse(second.mail(false).single().read)
        assertEquals(setOf(1L), opened.replyTo(2, false))
        assertEquals(setOf(1L, 3L), opened.replyTo(2, true))
        assertEquals("Файл", first.attachments.preview(opened.files.single()))
    }

    @Test
    fun `unrelated users cannot open a letter or download attachments`() = runBlocking {
        val sent = sender.post(draft.copy(recipients = setOf(2L)))
        assertTrue(second.mail(false).isEmpty())
        assertThrows(ProjectFailure::class.java) { runBlocking { second.letter(sent.id) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { second.attachments.preview(sent.files.single()) } }
        Unit
    }

    @Test
    fun `failure preserves a draft and only successful send removes it`() {
        val box = Mailbox()
        box.compose(draft.copy(subject = "  "))
        val editor = checkNotNull(box.editor)
        assertThrows(ProjectFailure::class.java) { runBlocking { box.send(sender, editor, 1) } }
        assertEquals(editor, box.drafts.single())
        editor.draft = draft
        runBlocking { box.send(sender, editor, 1) }
        assertTrue(box.drafts.isEmpty())
        assertEquals(MailFolder.SENT, box.folder)
    }

    private fun mailbox(id: Long, name: String, role: Role): MailApi {
        val session = ClientSession(CurrentUser(id, name, role), "", "${role.name.lowercase()}@teamlink.test")
        return client.mail(session)
    }
}
