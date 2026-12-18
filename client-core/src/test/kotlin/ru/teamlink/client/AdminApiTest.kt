package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.dto.error
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress
import kotlin.time.Instant

class AdminApiTest {
    private val user = CurrentUser(3, "Администратор", Role.ADMIN)
    private val admin = ClientSession(user, LOCAL, "admin@teamlink.test")
    private val request = CreateUserRequest("anna@teamlink.test", "Анна Орлова", "test-only", Role.EXECUTOR)

    @Test
    fun `admin uses the users contract without a password in the response`() {
        val body = """
            {"id":7,"email":"anna@teamlink.test","fullName":"Анна Орлова",
             "role":"EXECUTOR","isActive":true,"emailNotify":false}
        """.trimIndent()
        val user = Json.decodeFromString<UserDto>(body)
        assertNull(user.lockedUntil)
        assertFalse(user.emailNotify)
        val payload = Json.parseToJsonElement(Json.encodeToString(request))
        val expected = """
            {"email":"anna@teamlink.test","fullName":"Анна Орлова","password":"test-only","role":"EXECUTOR"}
        """.trimIndent()
        assertEquals(Json.parseToJsonElement(expected), payload)
        assertEquals("""{"role":"MANAGER"}""", Json.encodeToString(UpdateUserRequest(role = Role.MANAGER)))
        assertEquals("""{"unlock":true}""", Json.encodeToString(UpdateUserRequest(unlock = true)))
        assertNotNull(request.copy(password = "short").error())
        assertNotNull(UpdateUserRequest().error(self = false))
    }

    @Test
    fun `create role change and block revoke sessions and never list password`() = runBlocking {
        val client = TestApiClient()
        val api = client.admin(admin)
        val created = api.create(request)
        val id = created.id
        val credentials = LoginRequest(request.email, request.password)
        val first = client.login(LOCAL, credentials)
        assertFalse(request.toString().contains(request.password))
        assertFalse(Json.encodeToString(created).contains(request.password))
        assertFalse(Json.encodeToString(api.users()).contains(request.password))
        val duplicate = request.copy(email = request.email.uppercase())
        assertThrows(AdminFailure::class.java) { runBlocking { api.create(duplicate) } }
        api.change(id, UpdateUserRequest(role = Role.MANAGER))
        assertThrows(LoginFailure::class.java) { runBlocking { client.currentUser(LOCAL, first.token) } }
        val second = client.login(LOCAL, credentials)
        assertEquals(Role.MANAGER, client.currentUser(LOCAL, second.token).role)
        api.change(id, UpdateUserRequest(isActive = false))
        assertThrows(LoginFailure::class.java) { runBlocking { client.login(LOCAL, credentials) } }
        api.change(id, UpdateUserRequest(isActive = true))
        assertThrows(LoginFailure::class.java) { runBlocking { client.currentUser(LOCAL, second.token) } }
        assertEquals(id, client.currentUser(LOCAL, client.login(LOCAL, credentials).token).id)
    }

    @Test
    fun `admin can clear a temporary login lock`() = runBlocking {
        val client = TestApiClient()
        val api = client.admin(admin)
        val login = LoginRequest("executor@teamlink.test", "test")
        repeat(5) {
            assertThrows(LoginFailure::class.java) { runBlocking { client.login(LOCAL, login.copy(password = "x")) } }
        }
        assertNotNull(api.users().single { it.id == 2L }.lockedUntil)
        assertThrows(LoginFailure::class.java) { runBlocking { client.login(LOCAL, login) } }
        assertNull(api.change(2, UpdateUserRequest(unlock = true)).lockedUntil)
        assertEquals(2L, client.currentUser(LOCAL, client.login(LOCAL, login).token).id)
    }

    @Test
    fun `only administrators can manage staff and cannot remove their own access`() {
        val client = TestApiClient()
        val manager = CurrentUser(1, "Менеджер", Role.MANAGER)
        val other = client.admin(ClientSession(manager, LOCAL, "manager@teamlink.test"))
        assertThrows(AdminFailure::class.java) { runBlocking { other.users() } }
        val api = client.admin(admin)
        fun denied(id: Long, change: UpdateUserRequest) {
            assertThrows(AdminFailure::class.java) { runBlocking { api.change(id, change) } }
        }
        denied(user.id, UpdateUserRequest(isActive = false))
        denied(user.id, UpdateUserRequest(role = Role.EXECUTOR))
        denied(manager.id, UpdateUserRequest(role = Role.EXECUTOR))
        assertNotNull(request.copy(fullName = " ").error())
        assertNotNull(request.copy(email = "wrong").error())
    }

    @Test
    fun `user routes use bearer and minimal updates and expire on unauthorized`() = runBlocking {
        val account = UserDto(7, request.email, request.fullName, request.role, true, true)
        val locked = account.copy(lockedUntil = Instant.parse("2099-01-01T00:00:00Z"))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val method = exchange.requestMethod
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests += "$method ${exchange.requestURI} $auth $body".trim()
            val json = when {
                method == "GET" -> Json.encodeToString(listOf(account))
                body == """{"unlock":true}""" -> Json.encodeToString(locked)
                method == "PATCH" -> Json.encodeToString(account.copy(isActive = false))
                else -> Json.encodeToString(account)
            }.toByteArray()
            val status = when {
                auth == "Bearer expired" -> UNAUTHORIZED
                method == "POST" -> CREATED
                else -> OK
            }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val origin = "$LOCAL:${server.address.port}"
                val api = client.admin(ClientSession(user, origin, "jwt"))
                assertEquals(listOf(account), api.users())
                assertEquals(account, api.create(request))
                assertFalse(api.change(account.id, UpdateUserRequest(isActive = false)).isActive)
                val denied = assertThrows(AdminFailure::class.java) {
                    runBlocking { api.change(account.id, UpdateUserRequest(unlock = true)) }
                }
                assertFalse(denied.expired)
                assertEquals(
                    listOf(
                        "GET /api/v1/users Bearer jwt",
                        "POST /api/v1/users Bearer jwt ${Json.encodeToString(request)}",
                        """PATCH /api/v1/users/7 Bearer jwt {"isActive":false}""",
                        """PATCH /api/v1/users/7 Bearer jwt {"unlock":true}""",
                    ),
                    requests,
                )
                val expired = client.admin(ClientSession(user, origin, "expired"))
                val failure = assertThrows(AdminFailure::class.java) { runBlocking { expired.users() } }
                assertTrue(failure.expired)
            }
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val LOCAL = "http://127.0.0.1"
        const val UNAUTHORIZED = 401
        const val OK = 200
        const val CREATED = 201
    }
}
