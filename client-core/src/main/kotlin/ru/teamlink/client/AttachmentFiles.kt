package ru.teamlink.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.MAX_FILE_SIZE
import ru.teamlink.shared.dto.attachmentError
import ru.teamlink.shared.dto.attachmentType
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

internal fun checkFile(name: String, size: Long): String {
    attachmentError(name, size)?.let { throw ProjectFailure(it) }
    return checkNotNull(attachmentType(name))
}

class PendingFile private constructor(
    val name: String,
    val size: Long,
    private val load: suspend () -> ByteArray,
) {
    internal constructor(name: String, bytes: ByteArray) : this(name, bytes.size.toLong(), { bytes.copyOf() })

    private val type = checkFile(name, size)

    internal suspend fun snapshot() = FileContent(name, type, load())

    internal companion object {
        fun select(file: File): PendingFile {
            val original = file.readChecked()
            val digest = original.fingerprint()
            return PendingFile(file.name, original.size.toLong()) {
                withContext(Dispatchers.IO) {
                    val current = file.readChecked()
                    if (!current.fingerprint().contentEquals(digest)) {
                        throw ProjectFailure("Файл «${file.name}» изменился. Прикрепите его заново.")
                    }
                    current
                }
            }
        }
    }
}

internal class FileContent(val name: String, val type: String, val bytes: ByteArray)

private fun ByteArray.fingerprint(): ByteArray = MessageDigest.getInstance("SHA-256").digest(this)

private fun File.readChecked(): ByteArray = try {
    if (!isFile) throw IOException()
    checkFile(name, length())
    inputStream().use { it.readNBytes(MAX_FILE_SIZE + 1) }.also { checkFile(name, it.size.toLong()) }
} catch (issue: ProjectFailure) {
    throw issue
} catch (_: IOException) {
    throw ProjectFailure("Не удалось открыть «$name». Проверьте файл или прикрепите его заново.")
}

internal suspend fun readFiles(files: List<File>, remaining: Int): List<PendingFile> = withContext(Dispatchers.IO) {
    if (files.size > remaining.coerceAtMost(FILE_LIMIT)) throw ProjectFailure("Можно прикрепить до $FILE_LIMIT файлов.")
    files.map { PendingFile.select(it) }
}

internal suspend fun writeDownload(file: File, data: ByteArray) = withContext(Dispatchers.IO) {
    checkFile(file.name, data.size.toLong())
    try {
        Files.write(file.toPath(), data, StandardOpenOption.CREATE_NEW)
    } catch (_: FileAlreadyExistsException) {
        throw ProjectFailure("Такой файл уже существует. Выберите другое имя.")
    }
}
