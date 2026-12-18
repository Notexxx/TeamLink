package ru.teamlink.server.auth

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.ErrorResponse
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.model.Role

class AuthRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `login returns JWT and users me returns CurrentUser`() = testApplication {
        val repository = createSeededRepository()
        configureTestApp(repository)

        val token = loginAs("manager@teamlink.test", "manager123")
        val meResponse = client.get(ApiPaths.ME) {
            bearerAuth(token)
        }

        assertEquals(HttpStatusCode.OK, meResponse.status)
        val currentUser = json.decodeFromString<CurrentUser>(meResponse.bodyAsText())
        assertEquals("Руководитель Проектов", currentUser.fullName)
        assertEquals(Role.MANAGER, currentUser.role)
    }

    @Test
    fun `users me without token returns 401 with ErrorResponse`() = testApplication {
        configureTestApp(createSeededRepository())

        val response = client.get(ApiPaths.ME)

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        val error = json.decodeFromString<ErrorResponse>(response.bodyAsText())
        assertEquals("UNAUTHORIZED", error.code)
    }

    @Test
    fun `sixth login attempt after 5 failures returns 423 Locked`() = testApplication {
        configureTestApp(createSeededRepository())

        repeat(AuthService.MAX_FAILED_LOGINS) {
            val failed = client.post(ApiPaths.LOGIN) {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(LoginRequest("executor@teamlink.test", "wrong-pass")))
            }
            assertEquals(HttpStatusCode.Unauthorized, failed.status)
        }

        val locked = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest("executor@teamlink.test", "executor123")))
        }
        assertEquals(HttpStatusCode.Locked, locked.status)
        val error = json.decodeFromString<ErrorResponse>(locked.bodyAsText())
        assertEquals("ACCOUNT_LOCKED", error.code)
    }

    @Test
    fun `only ADMIN can list and create users`() = testApplication {
        configureTestApp(createSeededRepository())

        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val adminToken = loginAs("admin@teamlink.test", "admin123")

        val forbiddenList = client.get(ApiPaths.USERS) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.Forbidden, forbiddenList.status)

        val newUserPayload = json.encodeToString(
            CreateUserRequest("new@teamlink.test", "Новый Сотрудник", "secret123", Role.EXECUTOR),
        )
        val forbiddenCreate = client.post(ApiPaths.USERS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(newUserPayload)
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenCreate.status)

        val createdResponse = client.post(ApiPaths.USERS) {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody(newUserPayload)
        }
        assertEquals(HttpStatusCode.Created, createdResponse.status)
        val created = json.decodeFromString<UserDto>(createdResponse.bodyAsText())
        assertEquals("new@teamlink.test", created.email)
        assertTrue(created.isActive)

        val duplicateResponse = client.post(ApiPaths.USERS) {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody(newUserPayload)
        }
        assertEquals(HttpStatusCode.Conflict, duplicateResponse.status)
    }

    @Test
    fun `admin can deactivate user and immediately revoke their token`() = testApplication {
        val repository = createSeededRepository()
        configureTestApp(repository)

        val adminToken = loginAs("admin@teamlink.test", "admin123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val executorId = checkNotNull(repository.findByEmail("executor@teamlink.test")).id
        val adminId = checkNotNull(repository.findByEmail("admin@teamlink.test")).id

        val selfLock = client.patch("${ApiPaths.USERS}/$adminId") {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(UpdateUserRequest(isActive = false)))
        }
        assertEquals(HttpStatusCode.BadRequest, selfLock.status)

        val deactivate = client.patch("${ApiPaths.USERS}/$executorId") {
            bearerAuth(adminToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(UpdateUserRequest(isActive = false)))
        }
        assertEquals(HttpStatusCode.OK, deactivate.status)
        val updated = json.decodeFromString<UserDto>(deactivate.bodyAsText())
        assertFalse(updated.isActive)

        val meAfterBan = client.get(ApiPaths.ME) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.Unauthorized, meAfterBan.status)

        val loginAfterBan = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest("executor@teamlink.test", "executor123")))
        }
        assertEquals(HttpStatusCode.Forbidden, loginAfterBan.status)
    }

    private fun createSeededRepository(): InMemoryUserRepository {
        val repository = InMemoryUserRepository()
        DevUserSeeder(repository, BcryptPasswordHasher(cost = TEST_BCRYPT_COST)).seedIfEmpty()
        return repository
    }

    private fun ApplicationTestBuilder.configureTestApp(repository: InMemoryUserRepository) {
        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = repository,
                    projectRepository = InMemoryProjectRepository(repository),
                    passwordHasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST),
                ),
            )
        }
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
