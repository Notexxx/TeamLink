package ru.teamlink.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

const val DEFAULT_SERVER = "http://localhost:8080"

fun serverOrigin(input: String): String? = try {
    origin(input)
} catch (_: LoginFailure) {
    null
}

internal class ServerAddress(private val directory: Path) {
    private val file = directory.resolve("server.txt")

    fun read(): String = try {
        val bytes = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
        originOnly(bytes.decodeToString()) ?: DEFAULT_SERVER
    } catch (_: IOException) {
        DEFAULT_SERVER
    } catch (_: SecurityException) {
        DEFAULT_SERVER
    }

    // После входа Compose убирает форму вместе с её областью корутин.
    suspend fun save(server: String) {
        val address = originOnly(server) ?: return
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                write(address)
            } catch (_: IOException) {
                // Недоступность настроек не должна прерывать вход.
            } catch (_: SecurityException) {
                // Профиль пользователя может быть доступен только для чтения.
            }
        }
    }

    private fun write(address: String) {
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "server-", ".tmp")
        try {
            Files.writeString(temp, address)
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun originOnly(value: String): String? {
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri == null || value.length > MAX_BYTES) return null
        val local = uri.host in setOf("localhost", "127.0.0.1", "[::1]")
        val allowed = uri.scheme == "https" || (uri.scheme == "http" && local)
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val validPort = uri.port == -1 || uri.port in 1..MAX_PORT
        val address = "${uri.scheme}://${uri.host}$port"
        return address.takeIf { allowed && validPort && uri.host != null && value.removeSuffix("/") == it }
    }

    companion object {
        private const val MAX_BYTES = 512
        private const val MAX_PORT = 65535

        fun forUser(): ServerAddress? = try {
            System.getProperty("user.home")?.takeIf { it.isNotBlank() }?.let {
                ServerAddress(Path.of(it, ".teamlink"))
            }
        } catch (_: InvalidPathException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
