package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import kotlinx.serialization.SerializationException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.DUPLICATE_PROJECT
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import ru.teamlink.shared.dto.UpdateProjectRequest
import java.io.IOException

interface ProjectApi {
    suspend fun list(): List<ProjectDto>
    suspend fun members(projectId: Long): List<ProjectMemberDto>
    suspend fun create(request: CreateProjectRequest): ProjectDto
    suspend fun update(id: Long, request: UpdateProjectRequest): ProjectDto
}

class ProjectFailure(val reason: String, val expired: Boolean = false) : IOException(reason)

internal class KtorProjects(
    private val http: HttpClient,
    private val origin: String,
    private val token: String,
) : ProjectApi {
    private val url = origin + ApiPaths.PROJECTS

    override suspend fun list(): List<ProjectDto> = http.get(url) { bearerAuth(token) }.result()

    override suspend fun members(projectId: Long): List<ProjectMemberDto> =
        http.get(origin + ApiPaths.projectMembers(projectId)) { bearerAuth(token) }.result()

    override suspend fun create(request: CreateProjectRequest): ProjectDto = http.post(url) {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(request)
    }.result()

    override suspend fun update(id: Long, request: UpdateProjectRequest): ProjectDto = http.patch("$url/$id") {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(request)
    }.result()

    private suspend inline fun <reified T> HttpResponse.result(): T {
        if (status.isSuccess()) return readBody<T>()
        throw when (status) {
            HttpStatusCode.Unauthorized -> ProjectFailure("Войдите заново.", expired = true)
            HttpStatusCode.Forbidden -> ProjectFailure("Недостаточно прав для этого действия.")
            HttpStatusCode.Conflict -> ProjectFailure(DUPLICATE_PROJECT)
            HttpStatusCode.NotFound -> ProjectFailure("Проект или раздел проектов недоступен на сервере.")
            else -> ProjectFailure("Сервер отклонил запрос. Попробуйте ещё раз.")
        }
    }

    private suspend inline fun <reified T> HttpResponse.readBody(): T = try {
        body<T>()
    } catch (_: ContentConvertException) {
        throw ProjectFailure(INVALID_PROJECT_RESPONSE)
    } catch (_: NoTransformationFoundException) {
        throw ProjectFailure(INVALID_PROJECT_RESPONSE)
    } catch (_: SerializationException) {
        throw ProjectFailure(INVALID_PROJECT_RESPONSE)
    }
}

private const val INVALID_PROJECT_RESPONSE = "Не удалось прочитать ответ сервера."
