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
import ru.teamlink.shared.api.project
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.TransferProject
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.dto.error
import ru.teamlink.shared.model.Role
import java.io.IOException
import kotlin.time.Clock

interface AdminApi {
    suspend fun projects(): List<ProjectDto>
    suspend fun transfer(id: Long, ownerId: Long)
    suspend fun users(): List<UserDto>
    suspend fun create(request: CreateUserRequest): UserDto
    suspend fun change(id: Long, change: UpdateUserRequest): UserDto
}

class AdminFailure(val reason: String, val expired: Boolean = false) : IOException(reason)

internal class KtorAdmin(
    private val http: HttpClient,
    private val url: String,
    private val session: ClientSession,
) : AdminApi {
    init {
        if (session.user.role != Role.ADMIN) throw AdminFailure("Требуются права администратора.")
    }

    override suspend fun projects(): List<ProjectDto> =
        http.get(url + ApiPaths.ALL_PROJECTS) { bearerAuth(session.token) }.accountResult()

    override suspend fun transfer(id: Long, ownerId: Long) {
        val response = http.patch(url + ApiPaths.project(id)) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(TransferProject(ownerId))
        }
        if (response.status == HttpStatusCode.NoContent) return
        if (!response.status.isSuccess()) throw transferFailure(response.status)
        val saved = response.accountResult<ProjectDto>()
        if (saved.id != id || saved.ownerId != ownerId) throw AdminFailure("Сервер не подтвердил передачу.")
    }

    private fun transferFailure(status: HttpStatusCode) = when (status) {
        HttpStatusCode.Conflict -> AdminFailure("Проверьте владельца и уникальность названия проекта.")
        HttpStatusCode.Forbidden -> AdminFailure("Нет прав на передачу проекта.")
        else -> failure(status)
    }

    override suspend fun users(): List<UserDto> =
        http.get(url + ApiPaths.USERS) { bearerAuth(session.token) }.accountResult()

    override suspend fun create(request: CreateUserRequest): UserDto {
        request.error()?.let { throw AdminFailure(it) }
        return http.post(url + ApiPaths.USERS) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.accountResult()
    }

    override suspend fun change(id: Long, change: UpdateUserRequest): UserDto {
        change.error(id == session.user.id)?.let { throw AdminFailure(it) }
        val saved = http.patch(url + ApiPaths.user(id)) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(change)
        }.accountResult<UserDto>()
        if (change.unlock == true && saved.lockedUntil?.let { it > Clock.System.now() } == true) {
            throw AdminFailure("Сервер не снял временную блокировку. Обновите список сотрудников.")
        }
        return saved
    }

    private suspend inline fun <reified T> HttpResponse.accountResult(): T {
        if (!status.isSuccess()) throw failure(status)
        return try {
            body<T>()
        } catch (_: ContentConvertException) {
            invalidResponse()
        } catch (_: NoTransformationFoundException) {
            invalidResponse()
        } catch (_: SerializationException) {
            invalidResponse()
        }
    }

    private fun invalidResponse(): Nothing = throw AdminFailure("Не удалось прочитать ответ сервера.")

    private fun failure(status: HttpStatusCode) = when (status) {
        HttpStatusCode.Unauthorized -> AdminFailure("Войдите заново.", expired = true)
        HttpStatusCode.Forbidden -> AdminFailure("Нет доступа к учётным записям.", expired = true)
        HttpStatusCode.Conflict -> AdminFailure("Проверьте уникальность e-mail и права владельца проектов.")
        else -> AdminFailure("Не удалось выполнить операцию. Обновите список сотрудников.")
    }
}
