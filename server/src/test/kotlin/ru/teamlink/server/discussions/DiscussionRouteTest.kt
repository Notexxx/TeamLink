package ru.teamlink.server.discussions

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import ru.teamlink.server.DiscussionRepositories
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.notifications.InMemoryNotificationRepository
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.EditComment
import ru.teamlink.shared.dto.ErrorResponse
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.TopicStatus

class DiscussionRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `unauthenticated discussion request returns 401`() = testApplication {
        configureApp()
        val response = client.get(ApiPaths.categories(1L))
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `category endpoints enforce roles, validation, and case-insensitive uniqueness`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val project = createProjectWithExecutor(harness, managerToken)

        val listResponse = client.get(ApiPaths.categories(project.id)) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.OK, listResponse.status)
        val initial = json.decodeFromString<List<TopicCategory>>(listResponse.bodyAsText())
        assertEquals(STANDARD_CATEGORIES_COUNT, initial.size)

        val forbidden = client.post(ApiPaths.categories(project.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CategoryChange("Дизайн", "#166B60")))
        }
        assertEquals(HttpStatusCode.Forbidden, forbidden.status)

        val createdResp = client.post(ApiPaths.categories(project.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CategoryChange("Дизайн", "#166B60")))
        }
        assertEquals(HttpStatusCode.Created, createdResp.status)
        val created = json.decodeFromString<TopicCategory>(createdResp.bodyAsText())
        assertEquals(project.id, created.projectId)

        val duplicateResp = client.post(ApiPaths.categories(project.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CategoryChange("  дизайн ", "#112233")))
        }
        assertEquals(HttpStatusCode.Conflict, duplicateResp.status)
        assertEquals("CONFLICT", json.decodeFromString<ErrorResponse>(duplicateResp.bodyAsText()).code)

        val editStandard = client.patch(ApiPaths.category(initial.first().id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CategoryChange("Новое", "#112233")))
        }
        assertEquals(HttpStatusCode.BadRequest, editStandard.status)

        val renamedResp = client.patch(ApiPaths.category(created.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CategoryChange("Интерфейс", "#224466")))
        }
        assertEquals(HttpStatusCode.OK, renamedResp.status)
        assertEquals("Интерфейс", json.decodeFromString<TopicCategory>(renamedResp.bodyAsText()).name)
    }

    @Test
    fun `topic endpoints support creation, filtering, and owner updates`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val project = createProjectWithExecutor(harness, managerToken)

        val createdResp = client.post(ApiPaths.topics(project.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TopicDraft("Подготовить API", "Нужны тесты", 1L)))
        }
        assertEquals(HttpStatusCode.Created, createdResp.status)
        val created = json.decodeFromString<Topic>(createdResp.bodyAsText())
        assertEquals(TopicStatus.OPEN, created.status)

        val forbiddenUpdate = client.patch(ApiPaths.topic(created.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TopicChange(status = TopicStatus.CLOSED)))
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenUpdate.status)

        val updatedResp = client.patch(ApiPaths.topic(created.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TopicChange(categoryId = 2L, status = TopicStatus.CLOSED)))
        }
        assertEquals(HttpStatusCode.OK, updatedResp.status)
        val updated = json.decodeFromString<Topic>(updatedResp.bodyAsText())
        assertEquals(TopicStatus.CLOSED, updated.status)
        assertEquals(2L, updated.categoryId)

        val filtered = client.get("${ApiPaths.topics(project.id)}?category=2&status=CLOSED") {
            bearerAuth(executorToken)
        }
        assertEquals(HttpStatusCode.OK, filtered.status)
        assertEquals(listOf(created.id), json.decodeFromString<List<Topic>>(filtered.bodyAsText()).map { it.id })

        val badFilter = client.get("${ApiPaths.topics(project.id)}?status=UNKNOWN") {
            bearerAuth(executorToken)
        }
        assertEquals(HttpStatusCode.BadRequest, badFilter.status)
    }

    @Test
    fun `comment endpoints handle attachments, author edits, closed topic, and member removal`() = testApplication {
        val harness = configureApp()
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id
        val project = createProjectWithExecutor(harness, managerToken)

        val topicResp = client.post(ApiPaths.topics(project.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TopicDraft("Ревью PR", "Проверяем логику", 1L)))
        }
        val topic = json.decodeFromString<Topic>(topicResp.bodyAsText())
        val pendingFile = harness.comments.seedPendingAttachment(executorId, "отчёт.pdf", SAMPLE_SIZE)

        val addResp = client.post(ApiPaths.comments(topic.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(AddComment("Выгрузил отчёт", listOf(pendingFile.id))))
        }
        assertEquals(HttpStatusCode.Created, addResp.status)
        val added = json.decodeFromString<Comment>(addResp.bodyAsText())
        assertEquals(listOf("отчёт.pdf"), added.files.map { it.name })

        val forbiddenEdit = client.patch(ApiPaths.comment(added.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(EditComment("Чужая правка")))
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenEdit.status)

        val editResp = client.patch(ApiPaths.comment(added.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(EditComment("Выгрузил финальный отчёт")))
        }
        assertEquals(HttpStatusCode.OK, editResp.status)
        val edited = json.decodeFromString<Comment>(editResp.bodyAsText())
        assertNotNull(edited.editedAt)
        assertEquals("Выгрузил финальный отчёт", edited.body)

        client.patch(ApiPaths.topic(topic.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TopicChange(status = TopicStatus.CLOSED)))
        }
        val commentInClosed = client.post(ApiPaths.comments(topic.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(AddComment("После закрытия", emptyList())))
        }
        assertEquals(HttpStatusCode.BadRequest, commentInClosed.status)

        client.delete(ApiPaths.member(project.id, executorId)) { bearerAuth(managerToken) }
        val removedList = client.get(ApiPaths.comments(topic.id)) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.Forbidden, removedList.status)

        val managerHistory = client.get(ApiPaths.comments(topic.id)) { bearerAuth(managerToken) }
        assertEquals(HttpStatusCode.OK, managerHistory.status)
        assertEquals(1, json.decodeFromString<List<Comment>>(managerHistory.bodyAsText()).size)
    }

    private suspend fun ApplicationTestBuilder.createProjectWithExecutor(
        harness: TestHarness,
        managerToken: String,
    ): ProjectDto {
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id
        val created = client.post(ApiPaths.PROJECTS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("Проект обсуждений", "Описание")))
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val project = json.decodeFromString<ProjectDto>(created.bodyAsText())
        val added = client.post(ApiPaths.member(project.id, executorId)) { bearerAuth(managerToken) }
        assertEquals(HttpStatusCode.Created, added.status)
        return project
    }

    private fun ApplicationTestBuilder.configureApp(): TestHarness {
        val users = InMemoryUserRepository()
        DevUserSeeder(users, BcryptPasswordHasher(cost = TEST_BCRYPT_COST)).seedIfEmpty()
        val projects = InMemoryProjectRepository(users)
        val categories = InMemoryCategoryRepository()
        val comments = InMemoryCommentRepository(users)
        val topics = InMemoryTopicRepository(users, lastCommentTimestamp = comments::latestActivityForTopic)

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    projectRepository = projects,
                    discussions = DiscussionRepositories(categories, topics, comments),
                    notificationRepository = InMemoryNotificationRepository(),
                    passwordHasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST),
                ),
            )
        }
        return TestHarness(users, comments)
    }

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private data class TestHarness(
        val users: InMemoryUserRepository,
        val comments: InMemoryCommentRepository,
    )

    private companion object {
        const val TEST_BCRYPT_COST = 4
        const val STANDARD_CATEGORIES_COUNT = 4
        const val SAMPLE_SIZE = 2048L
    }
}
