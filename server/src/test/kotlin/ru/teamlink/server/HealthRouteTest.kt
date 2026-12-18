package ru.teamlink.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.HealthResponse

class HealthRouteTest {
    @Test
    fun `health returns 200 when database is up`() = testApplication {
        application {
            teamLinkModule(ServerDependencies(isDatabaseHealthy = { true }))
        }

        val response = client.get(ApiPaths.HEALTH)
        val body = Json.decodeFromString<HealthResponse>(response.bodyAsText())

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(HealthResponse(status = "ok", database = "up"), body)
    }

    @Test
    fun `health returns 503 when database is down`() = testApplication {
        application {
            teamLinkModule(ServerDependencies(isDatabaseHealthy = { false }))
        }

        val response = client.get(ApiPaths.HEALTH)
        val body = Json.decodeFromString<HealthResponse>(response.bodyAsText())

        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertEquals(HealthResponse(status = "degraded", database = "down"), body)
    }
}
