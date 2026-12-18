package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.HealthResponse
import java.net.InetSocketAddress

class ConnectionStatusTest {
    @Test
    fun `health uses only an anonymous get and distinguishes database outages`() {
        val ok = Json.encodeToString(HealthResponse("ok", "up"))
        val down = Json.encodeToString(HealthResponse("degraded", "down"))
        assertEquals(ConnectionStatus.READY, probe(HttpStatusCode.OK, ok))
        assertEquals(ConnectionStatus.DATABASE, probe(HttpStatusCode.ServiceUnavailable, down))
        assertEquals(ConnectionStatus.INVALID, probe(HttpStatusCode.OK, down))
        assertEquals(ConnectionStatus.INVALID, probe(HttpStatusCode.ServiceUnavailable, ok))
        assertEquals(ConnectionStatus.INVALID, probe(HttpStatusCode.InternalServerError, ok))
    }

    @Test
    fun `unknown route and malformed responses cannot report success`() {
        assertEquals(ConnectionStatus.MISSING, probe(HttpStatusCode.NotFound, ""))
        assertEquals(ConnectionStatus.INVALID, probe(HttpStatusCode.OK, "<html>Proxy</html>"))
        assertEquals(ConnectionStatus.INVALID, probe(HttpStatusCode.OK, "{}"))
        assertEquals(ConnectionStatus.INVALID, probe(HttpStatusCode.OK, "<html/>", "text/html"))
    }

    @Test
    fun `invalid address is rejected before connecting`() = runBlocking {
        KtorApiClient().use { api ->
            for (address in listOf("http://example.org", "http://localhost:0", "https://example.org:")) {
                assertEquals(ConnectionStatus.ADDRESS, api.probe(address))
            }
        }
    }

    @Test
    fun `test mode does not report a live connection`() = runBlocking {
        TestApiClient().use { api ->
            assertEquals(ConnectionStatus.TEST_MODE, api.probe("http://localhost:8080"))
        }
    }

    private fun probe(status: HttpStatusCode, body: String, type: String = "application/json"): ConnectionStatus {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val authorization = exchange.requestHeaders.getFirst("Authorization")
            val size = exchange.requestBody.use { it.readBytes().size }
            requests.add("${exchange.requestMethod} ${exchange.requestURI} $authorization $size")
            exchange.responseHeaders.add("Content-Type", type)
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status.value, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            KtorApiClient().use { api ->
                val result = runBlocking { api.probe("http://127.0.0.1:${server.address.port}/") }
                assertEquals(listOf("GET ${ApiPaths.HEALTH} null 0"), requests)
                return result
            }
        } finally {
            server.stop(0)
        }
    }
}
