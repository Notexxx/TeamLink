package ru.teamlink.server.files

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.MultiPartData
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.api.files
import ru.teamlink.shared.dto.MAX_FILE_SIZE
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private const val FILE_PART_NAME = "file"
private const val ASCII_PRINTABLE_MIN = 32
private const val ASCII_PRINTABLE_MAX = 126

fun Route.fileRoutes(fileService: FileService) {
    authenticate(JWT_AUTH_NAME) {
        post(ApiPaths.files) {
            val actor = call.requireAuthenticatedUser()
            val part = call.receiveSingleUploadedFile()
            val uploaded = fileService.upload(actor, part.fileName, part.bytes)
            call.respond(HttpStatusCode.Created, uploaded)
        }

        get("${ApiPaths.files}/{id}") {
            val actor = call.requireAuthenticatedUser()
            val fileId = call.parameters["id"]?.toLongOrNull()
                ?: throw BadRequestException("Некорректный идентификатор файла.")
            val downloaded = fileService.download(actor, fileId)
            call.response.header(HttpHeaders.ContentDisposition, buildContentDisposition(downloaded.fileName))
            call.response.header("X-Content-Type-Options", "nosniff")
            call.respondBytes(
                bytes = downloaded.bytes,
                contentType = ContentType.parse(downloaded.mimeType),
                status = HttpStatusCode.OK,
            )
        }
    }
}

private class UploadedFilePart(
    val fileName: String,
    val bytes: ByteArray,
)

private suspend fun ApplicationCall.receiveSingleUploadedFile(): UploadedFilePart {
    if (!request.contentType().match(ContentType.MultiPart.FormData)) {
        throw BadRequestException("Ожидается multipart/form-data запрос с файлом.")
    }
    return extractSingleFilePart(receiveMultipart())
}

private suspend fun extractSingleFilePart(multipart: MultiPartData): UploadedFilePart {
    var uploaded: UploadedFilePart? = null
    var filePartsCount = 0
    multipart.forEachPart { part ->
        try {
            if (part is PartData.FileItem && (part.name == FILE_PART_NAME || part.name.isNullOrBlank())) {
                filePartsCount++
                if (filePartsCount == 1) {
                    val fileName = part.originalFileName.orEmpty()
                    val bytes = part.provider().readBuffer(MAX_FILE_SIZE + 1L).readByteArray()
                    uploaded = UploadedFilePart(fileName = fileName, bytes = bytes)
                }
            }
        } finally {
            part.release()
        }
    }
    if (filePartsCount > 1) {
        throw BadRequestException("За один запрос можно загрузить только один файл.")
    }
    return uploaded ?: throw BadRequestException("В запросе отсутствует файл в поле file.")
}

private fun buildContentDisposition(fileName: String): String {
    val asciiFallback = fileName.map { ch ->
        if (ch.code in ASCII_PRINTABLE_MIN..ASCII_PRINTABLE_MAX && ch != '"' && ch != '\\') ch else '_'
    }.joinToString("")
    val encodedUtf8 = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
    return "attachment; filename=\"$asciiFallback\"; filename*=UTF-8''$encodedUtf8"
}
