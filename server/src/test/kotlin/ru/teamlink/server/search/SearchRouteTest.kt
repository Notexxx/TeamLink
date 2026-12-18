package ru.teamlink.server.search

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SearchHit

class SearchRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `search requires auth, validates query, and decodes special characters`() = testApplication {
        val capturedQueries = mutableListOf<String>()
        val expectedHits = listOf(
            SearchHit(
                target = Destination(ResultKind.COMMENT, id = 8L, projectId = 3L, topicId = 7L),
                title = "Итоги",
                preview = "план + макет & отчёт",
                context = "Портал · Менеджер",
            ),
        )
        val users = InMemoryUserRepository()
        DevUserSeeder(users, BcryptPasswordHasher(cost = TEST_BCRYPT_COST)).seedIfEmpty()

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    searchRepository = SearchRepository { _, _, query, _ ->
                        capturedQueries += query
                        expectedHits
                    },
                    passwordHasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST),
                ),
            )
        }

        assertEquals(HttpStatusCode.Unauthorized, client.get("${ApiPaths.SEARCH}?q=макет").status)

        val token = loginAs("executor@teamlink.test", "executor123")
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get(ApiPaths.SEARCH) { bearerAuth(token) }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get(ApiPaths.SEARCH) {
                bearerAuth(token)
                parameter("q", "а")
            }.status,
        )

        val queryText = "план + макет & отчёт"
        val response = client.get(ApiPaths.SEARCH) {
            bearerAuth(token)
            parameter("q", " $queryText ")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf(queryText), capturedQueries)
        assertEquals(expectedHits, json.decodeFromString<List<SearchHit>>(response.bodyAsText()))
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private companion object {
        const val TEST_BCRYPT_COST = 4
    }
}
