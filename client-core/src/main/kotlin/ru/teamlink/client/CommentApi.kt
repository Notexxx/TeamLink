package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.api.readComments
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.EditComment
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.ReadComments

interface CommentApi {
    suspend fun list(topicId: Long): List<Comment>
    suspend fun markRead(topicId: Long, through: Long)
    suspend fun add(topicId: Long, body: String, files: List<PendingFile>): Comment
    suspend fun edit(id: Long, body: String): Comment
    val attachments: FileApi
}

internal fun validateReply(body: String, files: List<PendingFile> = emptyList()) {
    if (body.isBlank()) throw ProjectFailure("Введите текст комментария.")
    if (files.size > FILE_LIMIT) throw ProjectFailure("Можно прикрепить до $FILE_LIMIT файлов.")
}

internal class KtorComments(
    private val http: HttpClient,
    private val origin: String,
    private val token: String,
) : CommentApi {
    override val attachments: FileApi = KtorFiles(http, origin, token)

    override suspend fun list(topicId: Long): List<Comment> =
        http.get(origin + ApiPaths.comments(topicId)) { bearerAuth(token) }.result(CONFLICT)

    override suspend fun markRead(topicId: Long, through: Long) {
        val response = http.patch(origin + ApiPaths.readComments(topicId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(ReadComments(through))
        }
        // Сервер до внедрения отметок уже отдаёт комментарии. Не перекрываем их ошибкой фонового запроса.
        if (response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.MethodNotAllowed) return
        if (!response.status.isSuccess()) response.result<Unit>(CONFLICT)
    }

    override suspend fun add(topicId: Long, body: String, files: List<PendingFile>): Comment {
        validateReply(body, files)
        val payload = AddComment(body.trim(), attachments.upload(files))
        return http.post(origin + ApiPaths.comments(topicId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.result(CONFLICT)
    }

    override suspend fun edit(id: Long, body: String): Comment {
        validateReply(body)
        return http.patch(origin + ApiPaths.comment(id)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(EditComment(body.trim()))
        }.result(CONFLICT)
    }

    private companion object {
        const val CONFLICT = "Тема или комментарий изменились. Обновите обсуждение."
    }
}
