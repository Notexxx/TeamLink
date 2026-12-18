package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.ContentConvertException
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.HealthResponse
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.ProjectDto
import java.io.IOException
import java.net.URI

interface ApiClient : AutoCloseable {
    suspend fun probe(server: String): ConnectionStatus
    fun projects(session: ClientSession): ProjectApi
    fun admin(session: ClientSession): AdminApi
    fun topics(session: ClientSession): TopicApi
    suspend fun login(server: String, request: LoginRequest): LoginResponse
    suspend fun currentUser(server: String, token: String): CurrentUser
    suspend fun myProjects(session: ClientSession): List<ProjectDto> = projects(session).list()
}

internal class LoginFailure(val reason: String) : IOException(reason)

internal class KtorApiClient : DesktopApi {
    override fun mail(session: ClientSession): MailApi = KtorMail(http, origin(session.server), session.token)

    override fun chat(session: ClientSession): ChatApi = KtorChat(http, origin(session.server), session.token)

    private val http = HttpClient(CIO) {
        followRedirects = false
        install(WebSockets)
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        install(HttpTimeout) { requestTimeoutMillis = LOGIN_TIMEOUT_MS }
    }

    override val search: SearchApi = KtorSearch(http)

    override suspend fun probe(server: String): ConnectionStatus = try {
        val response = http.get(origin(server) + ApiPaths.HEALTH)
        when (response.status) {
            HttpStatusCode.OK, HttpStatusCode.ServiceUnavailable -> response.healthStatus()
            HttpStatusCode.NotFound -> ConnectionStatus.MISSING
            else -> ConnectionStatus.INVALID
        }
    } catch (_: LoginFailure) {
        ConnectionStatus.ADDRESS
    } catch (_: IOException) {
        ConnectionStatus.UNREACHABLE
    } catch (_: ContentConvertException) {
        ConnectionStatus.INVALID
    } catch (_: NoTransformationFoundException) {
        ConnectionStatus.INVALID
    } catch (_: SerializationException) {
        ConnectionStatus.INVALID
    }

    override suspend fun login(server: String, request: LoginRequest): LoginResponse =
        http.post(origin(server) + ApiPaths.LOGIN) {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.checkedBody()

    override fun topics(session: ClientSession): TopicApi =
        KtorTopics(http, origin(session.server), session.token)

    override suspend fun currentUser(server: String, token: String): CurrentUser =
        http.get(origin(server) + ApiPaths.ME) { bearerAuth(token) }.checkedBody()

    override fun projects(session: ClientSession): ProjectApi =
        KtorProjects(http, origin(session.server), session.token)

    override fun admin(session: ClientSession): AdminApi = KtorAdmin(http, origin(session.server), session)

    override fun close() = http.close()

    override val profile: ProfileApi = KtorProfile(http)
    override val notices: NoticeApi = KtorNotices(http)

    private companion object {
        const val LOGIN_TIMEOUT_MS = 15_000L
    }
}

private suspend fun HttpResponse.healthStatus(): ConnectionStatus {
    val health = body<HealthResponse>()
    return when {
        status == HttpStatusCode.OK && health == HealthResponse("ok", "up") -> ConnectionStatus.READY

        status == HttpStatusCode.ServiceUnavailable && health == HealthResponse("degraded", "down") ->
            ConnectionStatus.DATABASE

        else -> ConnectionStatus.INVALID
    }
}

internal fun origin(input: String): String {
    val uri = runCatching { URI(input.trim()) }.getOrNull()
    if (uri == null || !uri.isServerOrigin() || !uri.isSecureOrLocal()) {
        throw LoginFailure(ConnectionStatus.ADDRESS.message)
    }
    return uri.toString().removeSuffix("/")
}

private fun URI.isServerOrigin(): Boolean {
    val plainHost = host != null && rawUserInfo == null && !rawAuthority.endsWith(':')
    val validPort = port == -1 || port in 1..MAX_PORT
    val plainPath = rawPath in setOf("", "/") && rawQuery == null && rawFragment == null
    return plainHost && plainPath && validPort
}

private fun URI.isSecureOrLocal(): Boolean =
    scheme == "https" || (scheme == "http" && host in setOf("localhost", "127.0.0.1", "[::1]"))

private suspend inline fun <reified T> HttpResponse.checkedBody(): T = when (status) {
    HttpStatusCode.OK -> body<T>()

    HttpStatusCode.BadRequest, HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden ->
        throw LoginFailure(INVALID_LOGIN)

    HttpStatusCode.Locked, HttpStatusCode.TooManyRequests -> throw LoginFailure("Повторите через 15 минут.")

    HttpStatusCode.NotFound -> throw LoginFailure("Вход на этом сервере пока недоступен.")

    else -> throw LoginFailure("Сервер не смог обработать запрос. Попробуйте позже.")
}

private const val MAX_PORT = 65535
internal const val INVALID_LOGIN = "Неверный e-mail или пароль."
