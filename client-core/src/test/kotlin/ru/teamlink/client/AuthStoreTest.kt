package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress

class AuthStoreTest {
    @Test
    fun `manager accepts administrators and managers and rejects executors`() = runBlocking {
        val auth = AuthStore(TestApiClient(), setOf(Role.ADMIN, Role.MANAGER))
        for (role in listOf(Role.MANAGER, Role.ADMIN)) {
            auth.login(LOCAL, "${role.name.lowercase()}@teamlink.test", "test")
            assertEquals(role, (auth.status.value as AuthState.SignedIn).user.role)
            auth.logout()
            assertEquals(AuthState.SignedOut(), auth.status.value)
        }
        auth.login(LOCAL, "executor@teamlink.test", "test")
        assertInstanceOf(AuthState.SignedOut::class.java, auth.status.value)
        Unit
    }

    @Test
    fun `unknown account and incorrect password have the same error`() = runBlocking {
        val auth = AuthStore(TestApiClient(), Role.entries.toSet())
        auth.login(LOCAL, "unknown@teamlink.test", "test")
        val error = auth.status.value
        assertEquals(AuthState.SignedOut(INVALID_LOGIN), error)
        auth.login(LOCAL, "admin@teamlink.test", "wrong")
        assertEquals(error, auth.status.value)
    }

    @Test
    fun `rejects insecure remote addresses and credentials in the server URL`() = runBlocking {
        KtorApiClient().use { api ->
            val auth = AuthStore(api, Role.entries.toSet())
            for (address in listOf("http://teamlink.test", "https://user@teamlink.test", "$LOCAL?token=bad")) {
                auth.login(address, "user@teamlink.test", "test")
                val error = (auth.status.value as AuthState.SignedOut).error
                assertEquals("Укажите HTTPS-адрес сервера или http://localhost:8080", error)
            }
        }
    }

    @Test
    fun `login sends the bearer token only to users me`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<Pair<String, String?>>()
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += "${exchange.requestMethod} $path" to exchange.requestHeaders.getFirst("Authorization")
            val body = when (path) {
                ApiPaths.LOGIN -> """{"token":"test-token"}"""
                ApiPaths.ME -> """{"id":1,"fullName":"Артём","role":"EXECUTOR","extra":true}"""
                else -> error(path)
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(HTTP_OK, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            KtorApiClient().use { api ->
                val auth = AuthStore(api, Role.entries.toSet())
                auth.login("http://127.0.0.1:${server.address.port}/", "executor@teamlink.test", "test")
                assertEquals(Role.EXECUTOR, (auth.status.value as AuthState.SignedIn).user.role)
                assertEquals(
                    listOf("POST /api/v1/auth/login" to null, "GET /api/v1/users/me" to "Bearer test-token"),
                    requests,
                )
            }
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val LOCAL = "http://localhost:8080"
        const val HTTP_OK = 200
    }
}
