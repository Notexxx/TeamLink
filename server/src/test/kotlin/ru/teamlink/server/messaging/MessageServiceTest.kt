package ru.teamlink.server.messaging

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
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ReadMessages
import ru.teamlink.shared.model.Role
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class MessageServiceTest {
    private lateinit var users: InMemoryUserRepository
    private lateinit var messages: InMemoryMessageRepository
    private lateinit var publisher: RecordingRealtimePublisher
    private lateinit var service: MessageService
    private lateinit var manager: AuthenticatedUser
    private lateinit var executor: AuthenticatedUser
    private lateinit var third: AuthenticatedUser

    @BeforeEach
    fun setUp() {
        users = InMemoryUserRepository()
        messages = InMemoryMessageRepository()
        publisher = RecordingRealtimePublisher()
        val fixedClock = Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC)
        service = MessageService(messages, users, publisher, fixedClock)

        val managerRecord = users.create(NewUserData("manager@teamlink.test", "Менеджер", "hash", Role.MANAGER))
        val executorRecord = users.create(NewUserData("executor@teamlink.test", "Исполнитель", "hash", Role.EXECUTOR))
        val thirdRecord = users.create(NewUserData("third@teamlink.test", "Коллега", "hash", Role.EXECUTOR))

        manager = AuthenticatedUser(managerRecord.id, managerRecord.email, managerRecord.role)
        executor = AuthenticatedUser(executorRecord.id, executorRecord.email, executorRecord.role)
        third = AuthenticatedUser(thirdRecord.id, thirdRecord.email, thirdRecord.role)
    }

    @Test
    fun `sendMessage persists trimmed body, pushes events, and deduplicates by client_id`() = runBlocking {
        val clientId = UUID.randomUUID().toString()

        val first = service.sendMessage(manager, OutgoingMessage(executor.id, "  Привет!  ", clientId))
        assertTrue(first.created)
        assertEquals("Привет!", first.message.body)
        assertEquals(manager.id, first.message.senderId)
        assertEquals(executor.id, first.message.recipientId)
        assertFalse(first.message.read)
        assertEquals(
            listOf(
                executor.id to RealtimeEvent(
                    type = RealtimeEvent.MESSAGE_NEW,
                    messageId = first.message.id,
                    peerId = manager.id,
                ),
                manager.id to RealtimeEvent(
                    type = RealtimeEvent.MESSAGE_NEW,
                    messageId = first.message.id,
                    peerId = executor.id,
                ),
            ),
            publisher.events,
        )

        publisher.events.clear()
        val retry = service.sendMessage(manager, OutgoingMessage(executor.id, "Привет!", clientId))
        assertFalse(retry.created)
        assertEquals(first.message, retry.message)
        assertTrue(publisher.events.isEmpty())
    }

    @Test
    fun `reusing client_id for another recipient throws ConflictException`() = runBlocking {
        val clientId = UUID.randomUUID().toString()
        service.sendMessage(manager, OutgoingMessage(executor.id, "Первое", clientId))

        assertThrows(ConflictException::class.java) {
            runBlocking {
                service.sendMessage(manager, OutgoingMessage(third.id, "Другому", clientId))
            }
        }
        Unit
    }

    @Test
    fun `sendMessage validates self, body, uuid, missing and deactivated peers`() {
        val validUuid = UUID.randomUUID().toString()
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendMessage(manager, OutgoingMessage(manager.id, "Себе", validUuid)) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendMessage(manager, OutgoingMessage(executor.id, "   ", validUuid)) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking {
                val oversized = "a".repeat(MessageService.MAX_BODY_LENGTH + 1)
                service.sendMessage(manager, OutgoingMessage(executor.id, oversized, validUuid))
            }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.sendMessage(manager, OutgoingMessage(executor.id, "Привет", "not-a-uuid")) }
        }
        assertThrows(NotFoundException::class.java) {
            runBlocking { service.sendMessage(manager, OutgoingMessage(MISSING_USER_ID, "Привет", validUuid)) }
        }

        users.update(third.id, UpdateUserData(isActive = false))
        assertThrows(ForbiddenException::class.java) {
            runBlocking { service.sendMessage(manager, OutgoingMessage(third.id, "Привет", validUuid)) }
        }
        assertThrows(ForbiddenException::class.java) {
            service.getDialog(manager, third.id)
        }
        assertThrows(ForbiddenException::class.java) {
            runBlocking { service.markRead(manager, ReadMessages(third.id, 1L)) }
        }
    }

    @Test
    fun `getDialog paginates with cursor without auto-reading, and markRead advances monotonically`() = runBlocking {
        val sentIds = (1..DIALOG_MESSAGES_COUNT).map { index ->
            service.sendMessage(
                manager,
                OutgoingMessage(executor.id, "Сообщение $index", UUID.randomUUID().toString()),
            ).message.id
        }
        service.sendMessage(manager, OutgoingMessage(third.id, "Чужой диалог", UUID.randomUUID().toString()))
        publisher.events.clear()

        // Чтение истории не сбрасывает счётчики непрочитанных (важно для свёрнутого окна и фонового обновления)
        val olderPage = service.getDialog(executor, manager.id, limit = PAGE_SIZE, beforeId = sentIds.last())
        assertEquals(listOf("Сообщение 3", "Сообщение 4"), olderPage.map { it.body })
        assertTrue(publisher.events.isEmpty())
        assertEquals(mapOf(manager.id to DIALOG_MESSAGES_COUNT), messages.countUnreadBySender(executor.id))

        // Отметка прочтения до предпоследнего сообщения оставляет последнее непрочитанным
        service.markRead(executor, ReadMessages(with = manager.id, through = sentIds[sentIds.lastIndex - 1]))
        assertEquals(mapOf(manager.id to 1), messages.countUnreadBySender(executor.id))
        assertEquals(
            listOf(
                manager.id to RealtimeEvent(RealtimeEvent.MESSAGE_READ, peerId = executor.id),
                executor.id to RealtimeEvent(RealtimeEvent.MESSAGE_READ, peerId = manager.id),
            ),
            publisher.events,
        )

        val managerViewBefore = service.getDialog(manager, executor.id, limit = PAGE_SIZE)
        assertEquals(listOf(true, false), managerViewBefore.map { it.read })

        // Повторный markRead с меньшим или тем же through не шлёт лишних событий и не откатывает статус
        publisher.events.clear()
        service.markRead(executor, ReadMessages(with = manager.id, through = sentIds.first()))
        assertTrue(publisher.events.isEmpty())
        assertEquals(mapOf(manager.id to 1), messages.countUnreadBySender(executor.id))

        // Отмечаем последнее сообщение прочитанным
        service.markRead(executor, ReadMessages(with = manager.id, through = sentIds.last()))
        assertTrue(messages.countUnreadBySender(executor.id).isEmpty())
        val managerViewAfter = service.getDialog(manager, executor.id, limit = PAGE_SIZE)
        assertTrue(managerViewAfter.all { it.read })
    }

    @Test
    fun `getDialog and markRead validate limit and through`() {
        assertThrows(BadRequestException::class.java) {
            service.getDialog(manager, executor.id, limit = 0)
        }
        assertThrows(BadRequestException::class.java) {
            service.getDialog(manager, executor.id, limit = MessageService.MAX_LIMIT + 1)
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { service.markRead(executor, ReadMessages(manager.id, 0L)) }
        }
    }

    private class RecordingRealtimePublisher : RealtimePublisher {
        val events = mutableListOf<Pair<Long, RealtimeEvent>>()

        override fun onlineUserIds(): Set<Long> = emptySet()

        override suspend fun notifyUser(userId: Long, event: RealtimeEvent) {
            events += userId to event
        }
    }

    private companion object {
        const val MISSING_USER_ID = 999L
        const val DIALOG_MESSAGES_COUNT = 5
        const val PAGE_SIZE = 2
    }
}
