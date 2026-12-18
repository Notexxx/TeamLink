package ru.teamlink.client

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.teamlink.shared.model.Role
import java.nio.file.Files
import java.nio.file.Path

class ServerAddressTest {
    @Test
    fun `clients share only the last successful origin`(@TempDir dir: Path) = runBlocking {
        val manager = AuthStore(TestApiClient(), setOf(Role.MANAGER), ServerAddress(dir))
        assertEquals(DEFAULT_SERVER, manager.initialServer)
        manager.login(" $SITE/ ", "manager@teamlink.test", "test")
        manager.logout()
        assertEquals(SITE, Files.readString(dir.resolve("server.txt")))
        val workspace = AuthStore(TestApiClient(), Role.entries.toSet(), ServerAddress(dir))
        assertEquals(SITE, workspace.initialServer)
        workspace.login(LOCAL, "executor@teamlink.test", "test")
        assertEquals(LOCAL, ServerAddress(dir).read())
    }

    @Test
    fun `failed sign in and incorrect role leave settings unchanged`(@TempDir dir: Path) = runBlocking {
        val address = ServerAddress(dir)
        address.save(SITE)
        val auth = AuthStore(TestApiClient(), setOf(Role.MANAGER), address)
        auth.login(LOCAL, "manager@teamlink.test", "wrong")
        auth.login(LOCAL, "executor@teamlink.test", "test")
        assertEquals(SITE, address.read())
    }

    @Test
    fun `invalid settings never prefill the sign in form`(@TempDir dir: Path) = runBlocking {
        val address = ServerAddress(dir)
        val invalid = listOf(
            "http://teamlink.test",
            "https://user:pass@teamlink.test",
            "$SITE?token=test",
            "$SITE/path",
            "$SITE#fragment",
            "https://teamlink.test:65536",
            "https://teamlink.test:0",
            "https://teamlink.test:",
            "invalid",
        )
        for (value in invalid) {
            Files.writeString(dir.resolve("server.txt"), value)
            assertEquals(DEFAULT_SERVER, address.read())
            address.save(SITE)
            address.save(value)
            assertEquals(SITE, address.read())
        }
    }

    @Test
    fun `a settings error never blocks sign in`(@TempDir dir: Path) = runBlocking {
        val blocked = Files.createFile(dir.resolve("occupied"))
        val auth = AuthStore(TestApiClient(), setOf(Role.MANAGER), ServerAddress(blocked))
        assertEquals(DEFAULT_SERVER, auth.initialServer)
        auth.login(SITE, "manager@teamlink.test", "test")
        assertInstanceOf(AuthState.SignedIn::class.java, auth.status.value)
        assertEquals(0L, Files.size(blocked))
    }

    private companion object {
        const val SITE = "https://teamlink.test:8443"
        const val LOCAL = "http://127.0.0.1:8081"
    }
}
