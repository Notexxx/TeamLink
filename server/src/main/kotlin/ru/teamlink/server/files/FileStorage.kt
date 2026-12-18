package ru.teamlink.server.files

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID

interface FileStorage {
    fun save(bytes: ByteArray, extension: String): String
    fun read(storagePath: String): ByteArray?
    fun delete(storagePath: String)
}

/**
 * Локальное файловое хранилище с UUID-именами и защитой от path traversal.
 */
class LocalFileStorage(rootDir: Path) : FileStorage {
    private val normalizedRoot: Path = rootDir.toAbsolutePath().normalize()

    override fun save(bytes: ByteArray, extension: String): String {
        val normalizedExt = extension.lowercase()
        require(EXTENSION_PATTERN.matches(normalizedExt)) { "Недопустимое расширение файла." }
        Files.createDirectories(normalizedRoot)
        val storageKey = "${UUID.randomUUID()}.$normalizedExt"
        val target = resolveSafe(storageKey)
        Files.write(target, bytes, StandardOpenOption.CREATE_NEW)
        return storageKey
    }

    override fun read(storagePath: String): ByteArray? {
        val target = resolveSafe(storagePath)
        return if (Files.isRegularFile(target)) Files.readAllBytes(target) else null
    }

    override fun delete(storagePath: String) {
        val target = resolveSafe(storagePath)
        Files.deleteIfExists(target)
    }

    private fun resolveSafe(storagePath: String): Path {
        val invalid = storagePath.isBlank() ||
            storagePath.contains('/') ||
            storagePath.contains('\\') ||
            storagePath.contains("..") ||
            storagePath.any { it.isISOControl() }
        if (invalid) {
            throw IllegalArgumentException("Недопустимый путь к файлу в хранилище.")
        }
        val resolved = normalizedRoot.resolve(storagePath).normalize()
        if (resolved.parent != normalizedRoot) {
            throw IllegalArgumentException("Попытка выхода за пределы каталога хранилища.")
        }
        return resolved
    }

    private companion object {
        val EXTENSION_PATTERN = Regex("^[a-z0-9]{1,10}$")
    }
}
