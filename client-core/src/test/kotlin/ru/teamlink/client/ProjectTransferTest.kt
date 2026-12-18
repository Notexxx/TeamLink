package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress

class ProjectTransferTest {
    private val user = CurrentUser(3, "Администратор", Role.ADMIN)
    private val admin = ClientSession(user, "", "admin@teamlink.test")
    private val owner = ClientSession(CurrentUser(1, "Менеджер", Role.MANAGER), "", "manager@teamlink.test")
    private val target = ClientSession(CurrentUser(8, "Иван Иванов", Role.MANAGER), "", "ivanov@teamlink.test")

    @Test
    fun `transfer changes owner and keeps a unique member list`() = runBlocking {
        val client = TestApiClient()
        val api = client.admin(admin)
        val before = api.projects().first()
        val previous = client.projects(owner)
        val next = client.projects(target)
        assertThrows(AdminFailure::class.java) { runBlocking { client.admin(owner).transfer(before.id, 8) } }
        assertThrows(AdminFailure::class.java) { runBlocking { api.transfer(before.id, 2) } }
        api.transfer(before.id, 8)
        val updated = next.list().single()
        assertEquals(8L, updated.ownerId)
        assertEquals(before.memberCount + 1, updated.memberCount)
        assertThrows(ProjectFailure::class.java) { runBlocking { previous.members(before.id) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { previous.setMember(before.id, 2, false) } }
        api.transfer(before.id, 1)
        assertEquals(updated.memberCount, previous.members(before.id).size)
    }

    @Test
    fun `ownership is preserved on conflict or disabled manager`() = runBlocking {
        val client = TestApiClient()
        val api = client.admin(admin)
        val before = api.projects().first()
        val team = client.projects(owner).members(before.id)
        client.projects(target).create(CreateProjectRequest(before.name.uppercase(), ""))
        assertThrows(AdminFailure::class.java) { runBlocking { api.transfer(before.id, 8) } }
        api.change(8, UpdateUserRequest(isActive = false))
        assertThrows(AdminFailure::class.java) { runBlocking { api.transfer(2, 8) } }
        assertEquals(before, api.projects().first())
        assertEquals(team, client.projects(owner).members(before.id))
    }

    @Test
    fun `transfer sends only owner id and checks the returned project`() {
        val project = ProjectDto(1, 1, "Сайт", "", false, 1, 0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests += "${exchange.requestMethod} ${exchange.requestURI} $auth $body".trim()
            val json = when {
                exchange.requestMethod == "GET" -> Json.encodeToString(listOf(project))
                requests.size == 2 -> Json.encodeToString(project.copy(ownerId = 8))
                else -> Json.encodeToString(project)
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(HttpStatusCode.OK.value, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val session = ClientSession(user, "http://127.0.0.1:${server.address.port}", "jwt")
                val api = client.admin(session)
                runBlocking {
                    assertEquals(listOf(project), api.projects())
                    api.transfer(project.id, 8)
                }
                assertEquals("GET /api/v1/projects?scope=all Bearer jwt", requests.first())
                assertEquals("""PATCH /api/v1/projects/1 Bearer jwt {"ownerId":8}""", requests.last())
                assertThrows(AdminFailure::class.java) { runBlocking { api.transfer(project.id, 8) } }
            }
        } finally {
            server.stop(0)
        }
    }
}
