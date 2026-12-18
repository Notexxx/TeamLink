package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Letter
import ru.teamlink.shared.dto.SendLetter

internal data class MailDraft(
    val recipients: Set<Long>,
    val subject: String,
    val body: String,
    val files: List<PendingFile>,
) {
    val lengthError = letterLengthError(body)

    suspend fun prepare(api: FileApi): SendLetter {
        lengthError?.let { throw ProjectFailure(it) }
        val request = SendLetter(recipients, subject.trim(), body.trim(), files.map { 0L })
        request.error()?.let { throw ProjectFailure(it) }
        return request.copy(fileIds = api.upload(files))
    }
}

internal interface MailApi {
    val attachments: FileApi
    suspend fun mail(sent: Boolean): List<Letter>
    suspend fun letter(id: Long): Letter
    suspend fun post(draft: MailDraft): Letter
}

internal class KtorMail(
    private val http: HttpClient,
    private val origin: String,
    private val token: String,
) : MailApi {
    override val attachments = KtorFiles(http, origin, token)

    override suspend fun mail(sent: Boolean): List<Letter> =
        http.get(origin + ApiPaths.folder(sent)) { bearerAuth(token) }.result(CONFLICT)

    override suspend fun letter(id: Long): Letter =
        http.get(origin + ApiPaths.letter(id)) { bearerAuth(token) }.result(CONFLICT)

    override suspend fun post(draft: MailDraft): Letter {
        val request = draft.prepare(attachments)
        return http.post(origin + ApiPaths.MAIL) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.result(CONFLICT)
    }

    private companion object {
        const val CONFLICT = "Проверьте получателей письма и вложения."
    }
}
