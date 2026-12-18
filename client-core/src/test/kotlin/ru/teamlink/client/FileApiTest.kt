package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.MAX_FILE_SIZE
import java.io.File
import java.net.InetSocketAddress

class FileApiTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `reject unsafe names forbidden types and oversized selections`() {
        assertEquals("application/pdf", checkFile("План.PDF", MAX_FILE_SIZE.toLong()))
        for (name in listOf("../a.txt", "a.txt.exe", "bad\nname.csv", "a:b.png", "a\\b.txt")) {
            assertThrows(ProjectFailure::class.java) { checkFile(name, 1) }
        }
        assertThrows(ProjectFailure::class.java) { checkFile("a.txt", MAX_FILE_SIZE + 1L) }
        val files = List(FILE_LIMIT + 1) { File(dir, "a.txt") }
        val failure = assertThrows(ProjectFailure::class.java) { runBlocking { readFiles(files, FILE_LIMIT) } }
        assertTrue(failure.reason.contains("до $FILE_LIMIT"))
    }

    @Test
    fun `detect changes between choosing and sending without overwriting local files`() {
        val file = File(dir, "a.txt")
        file.writeText("one")
        val pending = runBlocking { readFiles(listOf(file), 1).single() }
        file.writeText("two")
        assertThrows(ProjectFailure::class.java) { runBlocking { pending.snapshot() } }
        assertThrows(ProjectFailure::class.java) { runBlocking { writeDownload(file, byteArrayOf(0)) } }
        assertEquals("two", file.readText())
        val copy = File(dir, "b.txt")
        runBlocking { writeDownload(copy, file.readBytes()) }
        assertEquals("two", copy.readText())
    }

    @Test
    fun `multipart retry and download enforce authorization size and response format`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        val payload = "План работ".toByteArray()
        server.createContext("/api/v1/files") { exchange ->
            val headers = exchange.requestHeaders
            val auth = headers.getFirst("Authorization")
            val path = exchange.requestURI.path
            val upload = exchange.requestMethod == "POST"
            val body = exchange.requestBody.use { it.readBytes() }.decodeToString()
            if (upload && headers.getFirst("Content-Type").startsWith("multipart/form-data")) requests += body
            val status = when {
                auth != "Bearer jwt" -> UNAUTHORIZED
                upload && requests.size == 1 -> REJECTED
                path.endsWith("/2") -> FORBIDDEN
                else -> OK
            }
            val json = """{"id":1}""".toByteArray()
            val response = if (upload) json else payload
            if (upload) exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            HttpClient(CIO) { install(ContentNegotiation) { json() } }.use { client ->
                val origin = "http://127.0.0.1:${server.address.port}"
                val api = KtorFiles(client, origin, "jwt")
                val files = listOf(PendingFile("plan.txt", payload))
                assertThrows(ProjectFailure::class.java) { runBlocking { api.upload(files) } }
                assertEquals(listOf(1L), api.upload(files))
                assertEquals(2, requests.size)
                assertTrue(requests.all { it.contains("plan.txt") && it.contains("План работ") })
                assertArrayEquals(payload, api.download(1))
                val file = Attachment(1, "plan.txt", payload.size.toLong())
                assertEquals("План работ", api.preview(file))
                assertThrows(ProjectFailure::class.java) { runBlocking { api.preview(file.copy(size = 1)) } }
                val denied = assertThrows(ProjectFailure::class.java) { runBlocking { api.download(2) } }
                assertFalse(denied.expired)
                val stale = KtorFiles(client, origin, "expired")
                val expired = assertThrows(ProjectFailure::class.java) { runBlocking { stale.download(1) } }
                assertTrue(expired.expired)
            }
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val OK = 200
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        const val REJECTED = 503
    }
}
