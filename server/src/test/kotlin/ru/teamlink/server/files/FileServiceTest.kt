package ru.teamlink.server.files

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.projects.NewProjectData
import ru.teamlink.shared.dto.MAX_FILE_SIZE
import ru.teamlink.shared.model.Role
import java.nio.file.Files
import java.nio.file.Path

class FileServiceTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `local storage uses uuid keys and rejects path traversal`() {
        val storage = LocalFileStorage(tempDir)
        val payload = "TeamLink storage test".toByteArray()
        val key = storage.save(payload, "PDF")

        assertTrue(key.endsWith(".pdf"))
        assertArrayEquals(payload, storage.read(key))

        listOf("../secret.txt", "nested/file.txt", "nested\\file.txt", "", "a\nb.txt").forEach { badKey ->
            assertThrows(IllegalArgumentException::class.java) { storage.read(badKey) }
            assertThrows(IllegalArgumentException::class.java) { storage.delete(badKey) }
        }
        assertThrows(IllegalArgumentException::class.java) { storage.save(payload, "../pdf") }

        storage.delete(key)
        assertNull(storage.read(key))
    }

    @Test
    fun `upload validates extension, filename, size and cleans up disk on repository failure`() {
        val fixture = createFixture()
        val sample = "План релиза".toByteArray()

        val uploaded = fixture.service.upload(fixture.executor, "План.PDF", sample)
        val stored = checkNotNull(fixture.files.findById(uploaded.id))
        assertEquals("application/pdf", stored.mimeType)
        assertEquals("План.PDF", stored.fileName)
        assertEquals(sample.size.toLong(), stored.size)

        val emptyUpload = fixture.service.upload(fixture.executor, "empty.txt", ByteArray(0))
        assertEquals(0L, checkNotNull(fixture.files.findById(emptyUpload.id)).size)

        listOf("../hack.txt", "run.exe", "bad\nname.csv", "a:b.png", "   ").forEach { badName ->
            assertThrows(BadRequestException::class.java) {
                fixture.service.upload(fixture.executor, badName, sample)
            }
        }
        assertThrows(BadRequestException::class.java) {
            fixture.service.upload(fixture.executor, "big.bin.txt", ByteArray(MAX_FILE_SIZE + 1))
        }

        val rollbackDir = tempDir.resolve("rollback")
        val rollbackStorage = LocalFileStorage(rollbackDir)
        val failingRepo = object : FileRepository {
            override fun create(data: NewAttachmentData): StoredAttachmentRecord = error("DB write failed")
            override fun findAccessContext(fileId: Long, userId: Long): AttachmentAccessContext? = null
        }
        val failingService = FileService(failingRepo, rollbackStorage, fixture.projects, AccessPolicy())
        assertThrows(IllegalStateException::class.java) {
            failingService.upload(fixture.executor, "report.txt", sample)
        }
        assertEquals(0L, Files.list(rollbackDir).use { it.count() })
    }

    @Test
    fun `download enforces pending uploader, project membership, and letter participant access`() {
        val fixture = createFixture()
        val payload = "Секретный документ".toByteArray()
        val pending = fixture.service.upload(fixture.executor, "spec.txt", payload)

        val downloadedByUploader = fixture.service.download(fixture.executor, pending.id)
        assertArrayEquals(payload, downloadedByUploader.bytes)
        assertEquals("text/plain", downloadedByUploader.mimeType)
        assertThrows(ForbiddenException::class.java) { fixture.service.download(fixture.manager, pending.id) }
        assertThrows(ForbiddenException::class.java) { fixture.service.download(fixture.admin, pending.id) }

        val project = fixture.projects.create(NewProjectData("Альфа", "Описание", fixture.manager.id))
        fixture.projects.addMember(project.id, fixture.executor.id)
        fixture.files.attachToComment(listOf(pending.id), fixture.executor.id, COMMENT_ID, project.id)

        assertArrayEquals(payload, fixture.service.download(fixture.manager, pending.id).bytes)
        assertArrayEquals(payload, fixture.service.download(fixture.executor, pending.id).bytes)
        assertArrayEquals(payload, fixture.service.download(fixture.admin, pending.id).bytes)
        assertThrows(ForbiddenException::class.java) { fixture.service.download(fixture.outsider, pending.id) }

        fixture.projects.removeMember(project.id, fixture.executor.id)
        assertThrows(ForbiddenException::class.java) { fixture.service.download(fixture.executor, pending.id) }

        val letterFile = fixture.service.upload(fixture.manager, "mail.csv", payload)
        fixture.files.attachToLetter(letterFile.id, LETTER_ID, fixture.manager.id, setOf(fixture.executor.id))
        assertArrayEquals(payload, fixture.service.download(fixture.manager, letterFile.id).bytes)
        assertArrayEquals(payload, fixture.service.download(fixture.executor, letterFile.id).bytes)
        assertThrows(ForbiddenException::class.java) { fixture.service.download(fixture.outsider, letterFile.id) }
        assertThrows(ForbiddenException::class.java) { fixture.service.download(fixture.admin, letterFile.id) }

        assertThrows(NotFoundException::class.java) { fixture.service.download(fixture.manager, MISSING_ID) }
        fixture.storage.delete(checkNotNull(fixture.files.findById(letterFile.id)).storagePath)
        assertThrows(NotFoundException::class.java) { fixture.service.download(fixture.manager, letterFile.id) }
    }

    private fun createFixture(): TestFixture {
        val users = InMemoryUserRepository()
        val admin = users.create(NewUserData("admin@t.test", "Админ", "hash", Role.ADMIN)).toAuth()
        val manager = users.create(NewUserData("manager@t.test", "Менеджер", "hash", Role.MANAGER)).toAuth()
        val executor = users.create(NewUserData("exec@t.test", "Исполнитель", "hash", Role.EXECUTOR)).toAuth()
        val outsider = users.create(NewUserData("other@t.test", "Внешний", "hash", Role.EXECUTOR)).toAuth()
        val projects = InMemoryProjectRepository(users)
        val files = InMemoryFileRepository()
        val storage = LocalFileStorage(tempDir.resolve("uploads"))
        val service = FileService(files, storage, projects, AccessPolicy())
        return TestFixture(projects, files, storage, service, admin, manager, executor, outsider)
    }

    private fun ru.teamlink.server.auth.UserRecord.toAuth(): AuthenticatedUser =
        AuthenticatedUser(id = id, email = email, role = role)

    private data class TestFixture(
        val projects: InMemoryProjectRepository,
        val files: InMemoryFileRepository,
        val storage: LocalFileStorage,
        val service: FileService,
        val admin: AuthenticatedUser,
        val manager: AuthenticatedUser,
        val executor: AuthenticatedUser,
        val outsider: AuthenticatedUser,
    )

    private companion object {
        const val COMMENT_ID = 10L
        const val LETTER_ID = 20L
        const val MISSING_ID = 999L
    }
}
