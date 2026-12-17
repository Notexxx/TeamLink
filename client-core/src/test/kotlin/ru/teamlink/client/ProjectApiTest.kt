package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.DUPLICATE_PROJECT
import ru.teamlink.shared.dto.PROJECT_NAME_LIMIT
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.dto.projectNameError
import ru.teamlink.shared.model.Role
import java.net.InetSocketAddress

class ProjectApiTest {
    private val manager = CurrentUser(1, "Менеджер", Role.MANAGER)

    @Test
    fun `name validation includes archived projects and excludes the edited project`() {
        val owned = listOf(ProjectDto(1, 1, "Сайт", "", true, 1, 0))
        assertEquals(DUPLICATE_PROJECT, projectNameError(" сайт ", owned, null))
        assertNull(projectNameError("Сайт", owned, 1))
        assertNotNull(projectNameError("  ", owned, null))
        assertNotNull(projectNameError("я".repeat(PROJECT_NAME_LIMIT + 1), owned, null))
        assertNull(projectNameError("я".repeat(PROJECT_NAME_LIMIT), owned, null))
    }

    @Test
    fun `mock project can be edited only outside the archive`() = runBlocking {
        val api = TestApiClient().projects(ClientSession(manager, LOCAL, "manager@teamlink.test"))
        val created = api.create(CreateProjectRequest("Сервис", "Описание"))
        val renamed = api.update(created.id, UpdateProjectRequest(name = "Портал"))
        assertEquals(created.copy(name = "Портал"), renamed)
        api.update(created.id, UpdateProjectRequest(isArchived = true))
        assertThrows(ProjectFailure::class.java) {
            runBlocking { api.update(created.id, UpdateProjectRequest(description = "Замена")) }
        }
        api.update(created.id, UpdateProjectRequest(isArchived = false))
        assertEquals(renamed, api.list().single { it.id == created.id })
    }

    @Test
    fun `executor cannot manage projects`() {
        val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        assertThrows(ProjectFailure::class.java) {
            TestApiClient().projects(ClientSession(user, LOCAL, "executor@teamlink.test"))
        }
    }

    @Test
    fun `workspace only shows memberships and the owner's new project stays private`() = runBlocking {
        TestApiClient().use { client ->
            val owner = ClientSession(manager, LOCAL, "manager@teamlink.test")
            val executor = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
            val member = ClientSession(executor, LOCAL, "executor@teamlink.test")
            val admin = ClientSession(CurrentUser(3, "Администратор", Role.ADMIN), LOCAL, "admin@teamlink.test")
            val created = client.projects(owner).create(CreateProjectRequest("Новый проект", ""))
            assertEquals(0, client.myProjects(owner).single { it.id == created.id }.unreadCommentCount)
            val assigned = client.myProjects(member)
            assertEquals(listOf(1L, 2L, 3L), assigned.map { it.id })
            assertEquals(listOf(3, 1, 0), assigned.map { it.unreadCommentCount })
            assertEquals(emptyList<ProjectDto>(), client.myProjects(admin))
            val wrongToken = ClientSession(executor, LOCAL, "manager@teamlink.test")
            assertThrows(ProjectFailure::class.java) { runBlocking { client.myProjects(wrongToken) } }
        }
        Unit
    }

    @Test
    fun `project requests use bearer and archive patch leaves unrelated fields intact`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        val project = ProjectDto(1, 1, "Сайт", "", false, 1, 0)
        server.createContext("/") { exchange ->
            val method = exchange.requestMethod
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests += "$method ${exchange.requestURI} $auth $body".trim()
            val json = when (method) {
                "GET" if auth == "Bearer member" -> Json.encodeToString(listOf(project.copy(unreadCommentCount = 2)))
                "GET" -> Json.encodeToString(listOf(project))
                "PATCH" -> Json.encodeToString(project.copy(isArchived = true))
                else -> Json.encodeToString(project)
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (method == "POST") CREATED else OK, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val api = client.projects(ClientSession(manager, "$LOCAL:${server.address.port}/", "jwt"))
                val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
                val session = ClientSession(user, "$LOCAL:${server.address.port}", "member")
                assertEquals(listOf(project.copy(unreadCommentCount = 2)), client.myProjects(session))
                assertEquals(listOf(project), api.list())
                assertEquals(project, api.create(CreateProjectRequest("Сайт", "")))
                assertEquals(project.copy(isArchived = true), api.update(1, UpdateProjectRequest(isArchived = true)))
                assertEquals(
                    listOf(
                        "GET /api/v1/projects Bearer member",
                        "GET /api/v1/projects Bearer jwt",
                        """POST /api/v1/projects Bearer jwt {"name":"Сайт","description":""}""",
                        """PATCH /api/v1/projects/1 Bearer jwt {"isArchived":true}""",
                    ),
                    requests,
                )
            }
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val LOCAL = "http://127.0.0.1"
        const val OK = 200
        const val CREATED = 201
    }
}
