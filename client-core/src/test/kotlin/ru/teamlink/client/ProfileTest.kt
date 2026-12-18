package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress

class ProfileTest {
    @Test
    fun `current user accepts the existing response and password changes respect the account minimum`() {
        val original = """{"id":2,"fullName":"Исполнитель","role":"EXECUTOR"}"""
        val user = Json.decodeFromString<CurrentUser>(original)
        assertEquals(CurrentUser(2, "Исполнитель", Role.EXECUTOR), user)
        assertFalse(user.mustChangePassword)
        assertNotNull(PasswordChange("test-only", "short").error())
        assertNotNull(PasswordChange("test-only", "test-only").error())
        assertNotNull(ProfileChange(" ", "Аналитик", false).error())
    }

    @Test
    fun `profile and password updates use separate authenticated endpoints`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableMapOf<String, String>()
        server.createContext("/") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            requests["${exchange.requestMethod} ${exchange.requestURI} $auth"] =
                exchange.requestBody.bufferedReader().use { it.readText() }
            val status = if (auth == "Bearer active") HttpStatusCode.NoContent else HttpStatusCode.Unauthorized
            exchange.sendResponseHeaders(status.value, -1)
            exchange.close()
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val origin = "http://127.0.0.1:${server.address.port}"
                val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
                val session = ClientSession(user, origin, "active")
                val change = ProfileChange("Анна", "Дизайнер", false)
                val password = PasswordChange("test-only", "replacement")
                runBlocking {
                    client.profile.update(session, change)
                    client.profile.password(session, password)
                }
                val data = requests.getValue("PATCH /api/v1/users/me Bearer active")
                assertEquals(change, Json.decodeFromString<ProfileChange>(data))
                val body = requests.getValue("PATCH /api/v1/users/me/password Bearer active")
                assertEquals(password, Json.decodeFromString<PasswordChange>(body))
                val expired = assertThrows(ProjectFailure::class.java) {
                    runBlocking { client.profile.update(ClientSession(user, origin, "expired"), change) }
                }
                assertTrue(expired.expired)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `temporary password has to be replaced and old tokens stop working`() = runBlocking {
        val client = TestApiClient()
        val user = CurrentUser(3, "Администратор", Role.ADMIN)
        val admin = client.admin(ClientSession(user, "", "admin@teamlink.test"))
        val request = CreateUserRequest("person@teamlink.test", "Тест", "test-only", Role.EXECUTOR)
        val result = admin.create(request)
        val first = LoginRequest(result.email, request.password)
        val token = client.login("", first).token
        val session = ClientSession(client.currentUser("", token), "", token)
        val change = ProfileChange("Имя", "Дизайнер", false)
        assertTrue(session.user.mustChangePassword)
        assertThrows(ProjectFailure::class.java) { runBlocking { client.myProjects(session) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { client.profile.update(session, change) } }
        val password = PasswordChange(first.password, "new-password")
        assertFalse(password.toString().contains(first.password))
        client.profile.password(session, password)
        assertThrows(LoginFailure::class.java) { runBlocking { client.login("", first) } }
        assertThrows(LoginFailure::class.java) { runBlocking { client.currentUser("", token) } }
        val newToken = client.login("", first.copy(password = password.replacement)).token
        val next = client.currentUser("", newToken)
        assertFalse(next.mustChangePassword)
        client.profile.update(ClientSession(next, "", newToken), change)
        val saved = client.currentUser("", newToken)
        assertEquals(change.fullName, saved.fullName)
        assertEquals(change.position, saved.position)
        assertFalse(saved.emailNotify)
    }
}
