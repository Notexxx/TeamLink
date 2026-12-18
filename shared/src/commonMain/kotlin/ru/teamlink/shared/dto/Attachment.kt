package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable

@Serializable
data class Attachment(val id: Long, val name: String, val size: Long)

@Serializable
data class UploadedFile(val id: Long)

const val FILE_LIMIT = 5
const val MAX_FILE_SIZE = 20 * 1024 * 1024

private val supportedTypes = mapOf(
    "txt" to "text/plain",
    "csv" to "text/csv",
    "pdf" to "application/pdf",
    "png" to "image/png",
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "zip" to "application/zip",
)

private const val NAME_LIMIT = 255

fun attachmentType(name: String): String? =
    supportedTypes[name.substringAfterLast('.', "").lowercase()]

fun attachmentError(name: String, size: Long): String? = when {
    name.isBlank() || name.length > NAME_LIMIT -> "Проверьте длину имени файла."
    name.any { it.isISOControl() || it in "/\\\":;<>|?*" } -> "Недопустимое имя файла."
    size !in 0L..MAX_FILE_SIZE.toLong() -> "Размер файла превышает 20 МБ."
    attachmentType(name) == null -> "Допустимы TXT, CSV, PDF, PNG, JPG, DOCX, XLSX, PPTX и ZIP."
    else -> null
}
