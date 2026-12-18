package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerializationException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ReadMessages
import java.io.IOException

internal interface DesktopApi : ApiClient {
    val profile: ProfileApi
    val notices: NoticeApi
    fun mail(session: ClientSession): MailApi
    fun chat(session: ClientSession): ChatApi
    val search: SearchApi
}

internal const val HISTORY_PAGE = 50

internal interface ChatApi {
    val events: Flow<LiveEvent>
    suspend fun contacts(): List<Contact>
    suspend fun history(peer: Long, before: Long? = null): List<Message>
    suspend fun send(message: OutgoingMessage): Message
    suspend fun readMessages(peer: Long, through: Long)
}

internal class ChatFailure(
    message: String,
    val expired: Boolean = false,
    val forbidden: Boolean = false,
) : IOException(message)

internal class KtorChat(
    private val http: HttpClient,
    private val origin: String,
    private val token: String,
) : ChatApi {
    override val events = RealtimeClient(http, origin, token).events

    override suspend fun contacts(): List<Contact> =
        http.get(origin + ApiPaths.CONTACTS) { bearerAuth(token) }.chatResult()

    override suspend fun history(peer: Long, before: Long?): List<Message> =
        http.get(origin + ApiPaths.MESSAGES) {
            bearerAuth(token)
            parameter("with", peer)
            parameter("limit", HISTORY_PAGE)
            before?.let { parameter("before", it) }
        }.chatResult()

    override suspend fun send(message: OutgoingMessage): Message =
        http.post(origin + ApiPaths.MESSAGES) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(message)
        }.chatResult()

    override suspend fun readMessages(peer: Long, through: Long) {
        val response = http.patch(origin + ApiPaths.MESSAGE_READ) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(ReadMessages(peer, through))
        }
        if (!response.status.isSuccess()) response.chatResult<Unit>()
    }

    private suspend inline fun <reified T> HttpResponse.chatResult(): T {
        if (!status.isSuccess()) {
            throw when (status) {
                HttpStatusCode.Unauthorized -> ChatFailure("Войдите заново.", expired = true)
                HttpStatusCode.Forbidden -> ChatFailure("Диалог недоступен.", forbidden = true)
                else -> ChatFailure("Сервер не смог обработать запрос. Повторите попытку.")
            }
        }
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

    private fun invalidResponse(): Nothing = throw ChatFailure("Не удалось прочитать ответ сервера.")
}
