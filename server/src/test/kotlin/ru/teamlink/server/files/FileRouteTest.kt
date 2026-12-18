package ru.teamlink.server.files

import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.teamlink.server.DiscussionRepositories
import ru.teamlink.server.FileDependencies
import ru.teamlink.server.ServerDependencies
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.discussions.InMemoryCategoryRepository
import ru.teamlink.server.discussions.InMemoryCommentRepository
import ru.teamlink.server.discussions.InMemoryTopicRepository
import ru.teamlink.server.notifications.InMemoryNotificationRepository
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.teamLinkModule
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.api.file
import ru.teamlink.shared.api.files
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.MAX_FILE_SIZE
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.dto.UploadedFile
import ru.teamlink.shared.model.Role
import java.nio.file.Path

class FileRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `unauthenticated upload and download return 401`() = testApplication {
        configureApp()
        assertEquals(HttpStatusCode.Unauthorized, client.post(ApiPaths.files).status)
        assertEquals(HttpStatusCode.Unauthorized, client.get(ApiPaths.file(1L)).status)
    }

    @Test
    fun `upload rejects non-multipart, missing part, invalid extension, and oversized payload`() = testApplication {
        configureApp()
        val token = loginAs("executor@teamlink.test", "executor123")

        val nonMultipart = client.post(ApiPaths.files) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"a.txt"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, nonMultipart.status)

        val missingPart = client.post(ApiPaths.files) {
            bearerAuth(token)
            setBody(MultiPartFormDataContent(formData { append("note", "no file") }))
        }
        assertEquals(HttpStatusCode.BadRequest, missingPart.status)

        val badExt = client.post(ApiPaths.files) {
            bearerAuth(token)
            setBody(multipartFile("malware.exe", "MZ".toByteArray(), "application/octet-stream"))
        }
        assertEquals(HttpStatusCode.BadRequest, badExt.status)

        val tooBig = client.post(ApiPaths.files) {
            bearerAuth(token)
            setBody(multipartFile("huge.txt", ByteArray(MAX_FILE_SIZE + 1), "text/plain"))
        }
        assertEquals(HttpStatusCode.BadRequest, tooBig.status)

        val badId = client.get("${ApiPaths.files}/abc") { bearerAuth(token) }
        assertEquals(HttpStatusCode.BadRequest, badId.status)

        val missing = client.get(ApiPaths.file(MISSING_FILE_ID)) { bearerAuth(token) }
        assertEquals(HttpStatusCode.NotFound, missing.status)
    }

    @Test
    fun `end-to-end upload, comment attachment, download headers, and access revocation`() = testApplication {
        val harness = configureApp()
        val adminToken = loginAs("admin@teamlink.test", "admin123")
        val managerToken = loginAs("manager@teamlink.test", "manager123")
        val executorToken = loginAs("executor@teamlink.test", "executor123")
        val outsiderToken = loginAs("outsider@teamlink.test", "outsider123")
        val executorId = checkNotNull(harness.users.findByEmail("executor@teamlink.test")).id

        val payload = "%PDF-1.4 TeamLink отчёт".toByteArray()
        val uploadResp = client.post(ApiPaths.files) {
            bearerAuth(executorToken)
            setBody(multipartFile("отчёт 2026.pdf", payload, "application/pdf"))
        }
        assertEquals(HttpStatusCode.Created, uploadResp.status)
        val uploaded = json.decodeFromString<UploadedFile>(uploadResp.bodyAsText())

        val pendingDownload = client.get(ApiPaths.file(uploaded.id)) { bearerAuth(executorToken) }
        assertEquals(HttpStatusCode.OK, pendingDownload.status)
        assertArrayEquals(payload, pendingDownload.bodyAsBytes())
        assertEquals("application/pdf", pendingDownload.contentType()?.withoutParameters().toString())
        val disposition = checkNotNull(pendingDownload.headers[HttpHeaders.ContentDisposition])
        assertTrue(disposition.contains("attachment"))
        assertTrue(disposition.contains("filename*=UTF-8''"))
        assertEquals("nosniff", pendingDownload.headers["X-Content-Type-Options"])

        val pendingOther = client.get(ApiPaths.file(uploaded.id)) { bearerAuth(managerToken) }
        assertEquals(HttpStatusCode.Forbidden, pendingOther.status)

        val project = createProjectWithExecutor(managerToken, executorId)
        val topicResp = client.post(ApiPaths.topics(project.id)) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(TopicDraft("Материалы", "Приложите отчёт", 1L)))
        }
        val topic = json.decodeFromString<Topic>(topicResp.bodyAsText())

        val commentResp = client.post(ApiPaths.comments(topic.id)) {
            bearerAuth(executorToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(AddComment("Готово", listOf(uploaded.id))))
        }
        assertEquals(HttpStatusCode.Created, commentResp.status)
        val comment = json.decodeFromString<Comment>(commentResp.bodyAsText())
        assertEquals(listOf("отчёт 2026.pdf"), comment.files.map { it.name })

        assertEquals(
            HttpStatusCode.OK,
            client.get(ApiPaths.file(uploaded.id)) { bearerAuth(managerToken) }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.get(ApiPaths.file(uploaded.id)) { bearerAuth(adminToken) }.status,
        )
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get(ApiPaths.file(uploaded.id)) { bearerAuth(outsiderToken) }.status,
        )

        client.delete(ApiPaths.member(project.id, executorId)) { bearerAuth(managerToken) }
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get(ApiPaths.file(uploaded.id)) { bearerAuth(executorToken) }.status,
        )
    }

    private suspend fun ApplicationTestBuilder.createProjectWithExecutor(
        managerToken: String,
        executorId: Long,
    ): ProjectDto {
        val created = client.post(ApiPaths.PROJECTS) {
            bearerAuth(managerToken)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateProjectRequest("Проект файлов", "Описание")))
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val project = json.decodeFromString<ProjectDto>(created.bodyAsText())
        val added = client.post(ApiPaths.member(project.id, executorId)) { bearerAuth(managerToken) }
        assertEquals(HttpStatusCode.Created, added.status)
        return project
    }

    private fun ApplicationTestBuilder.configureApp(): TestHarness {
        val hasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST)
        val users = InMemoryUserRepository()
        DevUserSeeder(users, hasher).seedIfEmpty()
        users.create(NewUserData("outsider@teamlink.test", "Внешний", hasher.hash("outsider123"), Role.EXECUTOR))

        val projects = InMemoryProjectRepository(users)
        val categories = InMemoryCategoryRepository()
        val files = InMemoryFileRepository()
        var topicsRef: InMemoryTopicRepository? = null
        val comments = InMemoryCommentRepository(
            userRepository = users,
            fileRepository = files,
            projectForTopic = { topicId -> topicsRef?.findById(topicId)?.projectId },
        )
        val topics = InMemoryTopicRepository(users, lastCommentTimestamp = comments::latestActivityForTopic)
        topicsRef = topics

        application {
            teamLinkModule(
                ServerDependencies(
                    isDatabaseHealthy = { true },
                    userRepository = users,
                    projectRepository = projects,
                    discussions = DiscussionRepositories(categories, topics, comments),
                    files = FileDependencies(files, LocalFileStorage(tempDir.resolve("route-uploads"))),
                    notificationRepository = InMemoryNotificationRepository(),
                    passwordHasher = hasher,
                ),
            )
        }
        return TestHarness(users)
    }

    private fun multipartFile(fileName: String, bytes: ByteArray, contentType: String) = MultiPartFormDataContent(
        formData {
            append(
                "file",
                bytes,
                Headers.build {
                    append(HttpHeaders.ContentType, contentType)
                    append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                },
            )
        },
    )

    private suspend fun ApplicationTestBuilder.loginAs(email: String, password: String): String {
        val response = client.post(ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(LoginRequest(email, password)))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString<LoginResponse>(response.bodyAsText()).token
    }

    private data class TestHarness(val users: InMemoryUserRepository)

    private companion object {
        const val TEST_BCRYPT_COST = 4
        const val MISSING_FILE_ID = 999L
    }
}
