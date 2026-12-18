package ru.teamlink.server.mail

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.auth.UpdateUserData
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.files.InMemoryFileRepository
import ru.teamlink.server.files.NewAttachmentData
import ru.teamlink.server.messaging.RealtimeEvent
import ru.teamlink.server.messaging.RealtimePublisher
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.SendLetter
import ru.teamlink.shared.model.Role
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class MailServiceTest {
    private lateinit var users: InMemoryUserRepository
    private lateinit var files: InMemoryFileRepository
    private lateinit var mailRepo: InMemoryMailRepository
    private lateinit var publisher: RecordingRealtimePublisher
    private lateinit var emailSender: RecordingEmailSender
    private lateinit var service: MailService

    private lateinit var admin: AuthenticatedUser
    private lateinit var manager: AuthenticatedUser
    private lateinit var executor: AuthenticatedUser
    private lateinit var silentExecutor: AuthenticatedUser

    @BeforeEach
    fun setUp() {
        users = InMemoryUserRepository()
        files = InMemoryFileRepository()
        mailRepo = InMemoryMailRepository(users, files)
        publisher = RecordingRealtimePublisher()
        emailSender = RecordingEmailSender()
        val fixedClock = Clock.fixed(Instant.parse("2026-12-18T14:00:00Z"), ZoneOffset.UTC)
        service = MailService(mailRepo, users, publisher, emailSender, fixedClock)

        val adminRec = users.create(NewUserData("admin@teamlink.test", "Администратор", "hash", Role.ADMIN))
        val managerRec = users.create(NewUserData("manager@teamlink.test", "Менеджер", "hash", Role.MANAGER))
        val execRec = users.create(NewUserData("executor@teamlink.test", "Исполнитель", "hash", Role.EXECUTOR))
        val silentRec = users.create(NewUserData("silent@teamlink.test", "Тихий Коллега", "hash", Role.EXECUTOR))
        users.update(silentRec.id, UpdateUserData(emailNotify = false))

        admin = AuthenticatedUser(adminRec.id, adminRec.email, adminRec.role)
        manager = AuthenticatedUser(managerRec.id, managerRec.email, managerRec.role)
        executor = AuthenticatedUser(execRec.id, execRec.email, execRec.role)
        silentExecutor = AuthenticatedUser(silentRec.id, silentRec.email, silentRec.role)
    }

    @Test
    fun `sendLetter trims fields, pushes WS events, and sends SMTP only to emailNotify recipients`() = runBlocking {
        val file = createPendingFile(manager.id, "отчёт.pdf")

        val sent = service.sendLetter(
            manager,
            SendLetter(
                recipientIds = setOf(executor.id, silentExecutor.id),
                subject = "  План релиза  ",
                body = "  Прошу ознакомиться с файлом.  ",
                fileIds = listOf(file.id, file.id),
            ),
        )

        assertEquals("План релиза", sent.subject)
        assertEquals("Прошу ознакомиться с файлом.", sent.body)
        assertEquals(manager.id, sent.sender.id)
        assertEquals(listOf(executor.id, silentExecutor.id), sent.recipients.map { it.id })
        assertEquals(listOf(file.id), sent.files.map { it.id })
        assertTrue(sent.read)

        assertEquals(
            listOf(
                executor.id to RealtimeEvent(RealtimeEvent.MAIL_NEW, userId = manager.id, letterId = sent.id),
                silentExecutor.id to RealtimeEvent(RealtimeEvent.MAIL_NEW, userId = manager.id, letterId = sent.id),
            ),
            publisher.events,
        )

        assertEquals(1, emailSender.sent.size)
        val email = emailSender.sent.single()
        assertEquals(executor.email, email.to)
        assertEquals("[TeamLink] Новое письмо: План релиза", email.subject)
        assertTrue(email.body.contains("отчёт.pdf"))
        assertTrue(email.body.contains("Прошу ознакомиться с файлом."))
    }

    @Test
    fun `sendLetter allows empty body when attachment is provided and ignores SMTP failure`() = runBlocking {
        val file = createPendingFile(manager.id, "схема.png")
        val failingService = MailService(
            mailRepository = mailRepo,
            userRepository = users,
            realtimePublisher = publisher,
            emailSender = EmailSender { error("SMTP down") },
        )

        val sent = failingService.sendLetter(
            manager,
            SendLetter(
                recipientIds = setOf(executor.id),
                subject = "Только вложение",
                body = "   ",
                fileIds = listOf(file.id),
            ),
        )

        assertEquals("", sent.body)
        assertEquals(listOf(file.id), sent.files.map { it.id })
        assertEquals(1, failingService.listInbox(executor).size)
    }

    @Test
    fun `sendLetter validates payload, self-send, missing or deactivated recipients, and files`() {
        val ownFile = createPendingFile(manager.id, "a.txt")
        val foreignFile = createPendingFile(executor.id, "b.txt")

        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendLetter(manager, SendLetter(emptySet(), "Тема", "Текст", emptyList())) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendLetter(manager, SendLetter(setOf(executor.id), "  ", "Текст", emptyList())) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendLetter(manager, SendLetter(setOf(executor.id), "Тема", "  ", emptyList())) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendLetter(manager, SendLetter(setOf(manager.id), "Тема", "Себе", emptyList())) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking {
                val tooMany = (1L..(FILE_LIMIT + 1L)).toList()
                service.sendLetter(manager, SendLetter(setOf(executor.id), "Тема", "Текст", tooMany))
            }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking {
                val oversized = "x".repeat(MailService.MAX_BODY_LENGTH + 1)
                service.sendLetter(manager, SendLetter(setOf(executor.id), "Тема", oversized, emptyList()))
            }
        }
        assertThrows(NotFoundException::class.java) {
            runBlocking { service.sendLetter(manager, SendLetter(setOf(MISSING_ID), "Тема", "Текст", emptyList())) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking {
                service.sendLetter(manager, SendLetter(setOf(executor.id), "Тема", "Текст", listOf(foreignFile.id)))
            }
        }

        users.update(silentExecutor.id, UpdateUserData(isActive = false))
        assertThrows(ConflictException::class.java) {
            runBlocking {
                service.sendLetter(manager, SendLetter(setOf(silentExecutor.id), "Тема", "Текст", emptyList()))
            }
        }

        runBlocking {
            service.sendLetter(manager, SendLetter(setOf(executor.id), "Первое", "Текст", listOf(ownFile.id)))
        }
        assertThrows(ConflictException::class.java) {
            runBlocking {
                service.sendLetter(manager, SendLetter(setOf(executor.id), "Повтор файла", "Текст", listOf(ownFile.id)))
            }
        }
    }

    @Test
    fun `getLetter enforces strict participant privacy even against ADMIN and tracks independent read flags`() =
        runBlocking {
            val sent = service.sendLetter(
                manager,
                SendLetter(setOf(executor.id, silentExecutor.id), "Приватная тема", "Секрет", emptyList()),
            )

            assertFalse(service.listInbox(executor).single().read)
            assertFalse(service.listInbox(silentExecutor).single().read)
            assertTrue(service.listSent(manager).single().read)

            assertThrows(ForbiddenException::class.java) {
                service.getLetter(admin, sent.id)
            }
            assertThrows(NotFoundException::class.java) {
                service.getLetter(manager, MISSING_ID)
            }

            val opened = service.getLetter(executor, sent.id)
            assertTrue(opened.read)
            assertTrue(service.listInbox(executor).single().read)
            assertFalse(service.listInbox(silentExecutor).single().read)
            assertTrue(service.getLetter(manager, sent.id).read)
        }

    private fun createPendingFile(uploaderId: Long, name: String) = files.create(
        NewAttachmentData(
            uploaderId = uploaderId,
            fileName = name,
            size = SAMPLE_FILE_SIZE,
            mimeType = "text/plain",
            storagePath = "stored-$name",
        ),
    )

    private class RecordingRealtimePublisher : RealtimePublisher {
        val events = mutableListOf<Pair<Long, RealtimeEvent>>()

        override fun onlineUserIds(): Set<Long> = emptySet()

        override suspend fun notifyUser(userId: Long, event: RealtimeEvent) {
            events += userId to event
        }
    }

    private class RecordingEmailSender : EmailSender {
        val sent = mutableListOf<OutgoingEmail>()

        override fun send(message: OutgoingEmail) {
            sent += message
        }
    }

    private companion object {
        const val MISSING_ID = 999L
        const val SAMPLE_FILE_SIZE = 128L
    }
}
