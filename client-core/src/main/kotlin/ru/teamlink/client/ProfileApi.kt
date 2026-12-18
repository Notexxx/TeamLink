package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange

internal interface ProfileApi {
    suspend fun update(session: ClientSession, request: ProfileChange)
    suspend fun password(session: ClientSession, request: PasswordChange)
}

internal class KtorProfile(private val http: HttpClient) : ProfileApi {
    override suspend fun update(session: ClientSession, request: ProfileChange) {
        request.error()?.let { throw ProjectFailure(it) }
        apply(session, ApiPaths.ME, request)
    }

    override suspend fun password(session: ClientSession, request: PasswordChange) {
        request.error()?.let { throw ProjectFailure(it) }
        apply(session, ApiPaths.PASSWORD, request)
    }

    private suspend inline fun <reified T : Any> apply(session: ClientSession, path: String, request: T) {
        val response = http.patch(origin(session.server) + path) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (response.status == HttpStatusCode.Unauthorized) throw ProjectFailure("Войдите заново.", expired = true)
        if (!response.status.isSuccess()) throw ProjectFailure("Не удалось сохранить изменения. Проверьте данные.")
    }
}
