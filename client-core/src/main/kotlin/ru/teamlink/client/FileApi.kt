package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.api.file
import ru.teamlink.shared.api.files
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.MAX_FILE_SIZE
import ru.teamlink.shared.dto.UploadedFile

internal interface FileApi {
    suspend fun upload(files: List<PendingFile>): List<Long>
    suspend fun download(fileId: Long): ByteArray
}

internal class KtorFiles(
    private val http: HttpClient,
    private val origin: String,
    private val token: String,
) : FileApi {
    override suspend fun upload(files: List<PendingFile>): List<Long> {
        if (files.size > FILE_LIMIT) throw ProjectFailure("Можно прикрепить до $FILE_LIMIT файлов.")
        return files.map { pending ->
            val file = pending.snapshot()
            val response = http.post(origin + ApiPaths.files) {
                bearerAuth(token)
                setBody(file.multipart())
            }
            response.checkAccess()
            response.uploadedId()
        }
    }

    override suspend fun download(fileId: Long): ByteArray =
        http.prepareGet(origin + ApiPaths.file(fileId)) { bearerAuth(token) }.execute { response ->
            response.checkAccess()
            val data = response.bodyAsChannel().readBuffer(MAX_FILE_SIZE + 1L).readByteArray()
            if (data.size > MAX_FILE_SIZE) throw ProjectFailure("Размер файла превышает 20 МБ.")
            data
        }

    private fun HttpResponse.checkAccess() {
        if (status == HttpStatusCode.Unauthorized) throw ProjectFailure("Войдите заново.", expired = true)
        if (!status.isSuccess()) throw ProjectFailure("Файл недоступен. Проверьте права и повторите попытку.")
    }

    private suspend fun HttpResponse.uploadedId(): Long = try {
        body<UploadedFile>().id.takeIf { it > 0 } ?: invalidAnswer()
    } catch (_: NoTransformationFoundException) {
        invalidAnswer()
    } catch (_: SerializationException) {
        invalidAnswer()
    } catch (_: ContentConvertException) {
        invalidAnswer()
    }

    private fun invalidAnswer(): Nothing = throw ProjectFailure("Сервер не подтвердил загрузку вложения.")
}

private fun FileContent.multipart() = MultiPartFormDataContent(
    formData {
        append(
            "file",
            bytes,
            Headers.build {
                append(HttpHeaders.ContentType, type)
                append(HttpHeaders.ContentDisposition, "filename=\"$name\"")
            },
        )
    },
)
