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
import ru.teamlink.shared.dto.Account
import ru.teamlink.shared.dto.AccountChange
import ru.teamlink.shared.dto.AccountCreated
import ru.teamlink.shared.dto.CreateAccount
import ru.teamlink.shared.model.Role
import java.io.IOException

interface AdminApi {
    suspend fun users(): List<Account>
    suspend fun create(request: CreateAccount): AccountCreated
    suspend fun change(id: Long, change: AccountChange): Account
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

    override suspend fun users(): List<Account> =
        http.get(url + ApiPaths.USERS) { bearerAuth(session.token) }.accountResult()

    override suspend fun create(request: CreateAccount): AccountCreated {
        request.error()?.let { throw AdminFailure(it) }
        return http.post(url + ApiPaths.USERS) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.accountResult()
    }

    override suspend fun change(id: Long, change: AccountChange): Account {
        change.error(id == session.user.id)?.let { throw AdminFailure(it) }
        return http.patch(url + ApiPaths.user(id)) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(change)
        }.accountResult()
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
