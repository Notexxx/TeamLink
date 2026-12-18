package ru.teamlink.client

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus
import java.net.InetSocketAddress
import kotlin.time.Instant

class TopicsTest {
    private val manager = CurrentUser(1, "Менеджер", Role.MANAGER)
    private val session = ClientSession(manager, LOCAL, "manager@teamlink.test")
    private val draft = TopicDraft("Макет", "Проверить", 1)

    @Test
    fun `categories belong to the owner project and standard labels cannot be overwritten`() = runBlocking {
        val client = TestApiClient()
        val api = client.topics(session)
        val member = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        val participant = client.topics(ClientSession(member, LOCAL, "executor@teamlink.test"))
        val change = CategoryChange("Дизайн", "#166B60")
        val row = api.category(1, null, change)
        assertEquals(row, participant.categories(1).single { it.id == row.id })
        assertThrows(ProjectFailure::class.java) { runBlocking { participant.category(1, row.id, change) } }
        api.create(1, draft.copy(categoryId = row.id))
        assertThrows(ProjectFailure::class.java) { runBlocking { api.category(1, null, change) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.category(1, 1, change) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.category(2, row.id, change) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.create(2, draft.copy(categoryId = row.id)) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.category(3, null, change) } }
        val renamed = api.category(1, row.id, change.copy(name = "Интерфейс"))
        assertEquals("Интерфейс", renamed.name)
    }

    @Test
    fun `topics are scoped to project and open count follows status`() = runBlocking {
        val client = TestApiClient()
        val projects = client.projects(session)
        val api = client.topics(session)
        val project = projects.create(CreateProjectRequest("Сервис", ""))
        suspend fun count() = projects.list().single { it.id == project.id }.openTopicCount
        assertEquals(emptyList<Topic>(), api.list(project.id))
        val created = api.create(project.id, draft)
        assertEquals(1, count())
        val edited = api.update(created.id, TopicChange(title = "Релиз", categoryId = 2))
        assertEquals(2L, edited.categoryId)
        api.update(created.id, TopicChange(status = TopicStatus.CLOSED))
        assertEquals(0, count())
        val reopened = api.update(created.id, TopicChange(status = TopicStatus.OPEN))
        assertEquals(1, count())
        assertEquals("Релиз", reopened.title)
        assertEquals(draft.body, reopened.body)
        assertEquals(listOf(reopened), api.list(project.id))
        assertEquals(false, api.list(1).contains(reopened))
        projects.update(project.id, UpdateProjectRequest(isArchived = true))
        assertThrows(ProjectFailure::class.java) { runBlocking { api.create(project.id, draft) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.update(created.id, TopicChange(title = "X")) } }
        assertEquals(listOf(reopened), api.list(project.id))
    }

    @Test
    fun `invalid drafts and wrong roles cannot modify manager data`() {
        val client = TestApiClient()
        val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        val member = client.topics(ClientSession(user, LOCAL, "executor@teamlink.test"))
        val created = runBlocking { member.create(1, draft) }
        assertEquals(user.id, created.author.id)
        val change = TopicChange(status = TopicStatus.CLOSED)
        assertThrows(ProjectFailure::class.java) { runBlocking { member.update(created.id, change) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { member.create(3, draft) } }
        val other = runBlocking { client.projects(session).create(CreateProjectRequest("Скрытый", "")) }
        assertThrows(ProjectFailure::class.java) { runBlocking { member.list(other.id) } }
        val topics = client.topics(session)
        assertNotNull(draft.copy(title = "я".repeat(301)).titleError())
        assertThrows(ProjectFailure::class.java) { runBlocking { topics.create(1, draft.copy(title = " ")) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { topics.create(1, draft.copy(categoryId = -1)) } }
    }

    private fun sampleTopic() = Topic(
        7,
        draft.categoryId,
        draft.title,
        draft.body,
        TopicAuthor(manager.id, manager.fullName),
        TopicStatus.OPEN,
        Instant.fromEpochSeconds(0),
    )

    @Test
    fun `topic and category requests use bearer and send only changed fields`() = runBlocking {
        val category = TopicCategory(1, "Задача")
        val row = sampleTopic()
        val closed = row.copy(status = TopicStatus.CLOSED)
        val custom = TopicCategory(5, "Дизайн", "#166B60", 1)
        val renamed = custom.copy(name = "Макеты")
        val create = CategoryChange(custom.name, custom.color)
        val rename = create.copy(name = renamed.name)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val method = exchange.requestMethod
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests += "$method ${exchange.requestURI} $auth $body".trim()
            val json = when {
                exchange.requestURI.path.endsWith("categories/5") -> Json.encodeToString(renamed)
                method == "POST" && exchange.requestURI.path.endsWith("categories") -> Json.encodeToString(custom)
                method == "PATCH" -> Json.encodeToString(closed)
                method == "POST" -> Json.encodeToString(row)
                exchange.requestURI.path.endsWith("categories") -> Json.encodeToString(listOf(category))
                else -> Json.encodeToString(listOf(row))
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (method == "POST") CREATED else OK, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        try {
            KtorApiClient().use { client ->
                val api = client.topics(ClientSession(manager, "$LOCAL:${server.address.port}/", "jwt"))
                assertEquals(listOf(category), api.categories(1))
                assertEquals(custom, api.category(1, null, create))
                assertEquals(renamed, api.category(1, custom.id, rename))
                assertEquals(listOf(row), api.list(1))
                assertEquals(row, api.create(1, draft))
                assertEquals(closed, api.update(row.id, TopicChange(status = TopicStatus.CLOSED)))
                assertEquals(
                    listOf(
                        "GET /api/v1/projects/1/categories Bearer jwt",
                        "POST /api/v1/projects/1/categories Bearer jwt ${Json.encodeToString(create)}",
                        "PATCH /api/v1/categories/5 Bearer jwt ${Json.encodeToString(rename)}",
                        "GET /api/v1/projects/1/topics Bearer jwt",
                        "POST /api/v1/projects/1/topics Bearer jwt ${Json.encodeToString(draft)}",
                        """PATCH /api/v1/topics/7 Bearer jwt {"status":"CLOSED"}""",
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
