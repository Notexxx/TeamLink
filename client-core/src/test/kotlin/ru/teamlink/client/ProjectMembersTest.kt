package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.ProjectMemberDto
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress
import kotlin.time.Instant

class ProjectMembersTest {
    private val manager = CurrentUser(1, "Менеджер", Role.MANAGER)

    @Test
    fun `test data includes the owner and matches project counts including archives`() = runBlocking {
        TestApiClient().use { client ->
            val api = client.projects(ClientSession(manager, "", "manager@teamlink.test"))
            val created = api.create(CreateProjectRequest("Новый проект", ""))
            val owner = api.members(created.id).single()
            assertEquals(manager.id, owner.userId)
            for (project in api.list()) {
                val ids = api.members(project.id).map { it.userId }
                assertEquals(project.memberCount, ids.distinct().size)
                assertTrue(project.ownerId in ids)
            }
        }
    }

    @Test
    fun `membership changes update workspace and respect ownership and archive`() {
        TestApiClient().use { client ->
            val api = client.projects(ClientSession(manager, "", "manager@teamlink.test"))
            val executor = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
            val member = ClientSession(executor, "", "executor@teamlink.test")
            val other = CurrentUser(8, "Иван Иванов", Role.MANAGER)
            val outsider = client.projects(ClientSession(other, "", "ivanov@teamlink.test"))
            runBlocking {
                val project = api.create(CreateProjectRequest("Рабочая группа", ""))
                assertTrue(api.directory().any { it.id == executor.id })
                assertFalse(client.myProjects(member).any { it.id == project.id })
                repeat(2) { api.setMember(project.id, executor.id, true) }
                assertEquals(2, client.myProjects(member).single { it.id == project.id }.memberCount)
                assertEquals(2, api.members(project.id).size)
                api.setMember(project.id, executor.id, false)
                assertFalse(client.myProjects(member).any { it.id == project.id })
                assertEquals(1, api.list().single { it.id == project.id }.memberCount)
            }
            assertThrows(ProjectFailure::class.java) { runBlocking { api.setMember(1, manager.id, false) } }
            assertThrows(ProjectFailure::class.java) { runBlocking { api.setMember(3, executor.id, false) } }
            assertThrows(ProjectFailure::class.java) { runBlocking { outsider.setMember(1, executor.id, false) } }
        }
    }

    @Test
    fun `membership writes use bearer and accept no content`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            requests += "${exchange.requestMethod} ${exchange.requestURI} $auth"
            val status = if (requests.size > 2) HttpStatusCode.Forbidden else HttpStatusCode.NoContent
            exchange.sendResponseHeaders(status.value, -1)
            exchange.close()
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val session = ClientSession(manager, "http://127.0.0.1:${server.address.port}", "jwt")
                val projects = client.projects(session)
                runBlocking {
                    projects.setMember(7, 42, true)
                    projects.setMember(7, 42, false)
                }
                val denied = assertThrows(ProjectFailure::class.java) {
                    runBlocking { projects.setMember(7, 42, true) }
                }
                assertFalse(denied.expired)
                val target = "/api/v1/projects/7/members/42 Bearer jwt"
                assertEquals(listOf("POST $target", "DELETE $target", "POST $target"), requests)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `members use bearer token and keep the join instant`() {
        val json = """[{"userId":2,"fullName":"Анна","email":"a@example.org","joinedAt":"2026-12-01T10:00:00+03:00"}]"""
        val expected = ProjectMemberDto(2, "Анна", "a@example.org", Instant.parse("2026-12-01T07:00:00Z"))
        assertEquals(listOf(expected), fetch(HttpStatusCode.OK, json))
        assertTrue(fetch(HttpStatusCode.OK, "[]").isEmpty())
    }

    @Test
    fun `a denied request does not end a valid session or look like an empty team`() {
        val denied = assertThrows(ProjectFailure::class.java) { fetch(HttpStatusCode.Forbidden) }
        assertFalse(denied.expired)
        assertEquals("Недостаточно прав для этого действия.", denied.reason)
        val expired = assertThrows(ProjectFailure::class.java) { fetch(HttpStatusCode.Unauthorized) }
        assertTrue(expired.expired)
        assertThrows(ProjectFailure::class.java) { fetch(HttpStatusCode.OK, """[{"userId":1}]""") }
    }

    private fun fetch(status: HttpStatusCode, body: String = ""): List<ProjectMemberDto> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val auth = exchange.requestHeaders.getFirst("Authorization")
            requests += "${exchange.requestMethod} ${exchange.requestURI} $auth"
            exchange.responseHeaders.add("Content-Type", "application/json")
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status.value, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val session = ClientSession(manager, "http://127.0.0.1:${server.address.port}", "jwt")
                return runBlocking { client.projects(session).members(1) }
            }
        } finally {
            server.stop(0)
            assertEquals(listOf("GET /api/v1/projects/1/members Bearer jwt"), requests)
        }
    }
}
