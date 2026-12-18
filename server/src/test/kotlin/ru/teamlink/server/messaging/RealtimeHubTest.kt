package ru.teamlink.server.messaging

import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RealtimeHubTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `register and unregister track multi-session presence and notify peers`() = runBlocking {
        val hub = RealtimeHub()
        val user1Frames = mutableListOf<String>()
        val user2Frames = mutableListOf<String>()
        val user1SessionA = mockSession(user1Frames)
        val user1SessionB = mockSession(user1Frames)
        val user2Session = mockSession(user2Frames)

        hub.register(1L, user1SessionA)
        assertEquals(setOf(1L), hub.onlineUserIds())

        // Вторая сессия того же пользователя не дублирует presence
        hub.register(1L, user1SessionB)
        assertEquals(setOf(1L), hub.onlineUserIds())

        // Подключение пользователя 2 отправляет presence=true пользователю 1 (на обе сессии)
        hub.register(2L, user2Session)
        assertEquals(setOf(1L, 2L), hub.onlineUserIds())
        assertEquals(2, user1Frames.size)
        val onlineEvent = json.decodeFromString<RealtimeEvent>(user1Frames.first())
        assertEquals(RealtimeEvent(type = RealtimeEvent.PRESENCE, userId = 2L, online = true), onlineEvent)

        // Закрытие одной сессии пользователя 1 не переводит его в offline
        user2Frames.clear()
        hub.unregister(1L, user1SessionA)
        assertEquals(setOf(1L, 2L), hub.onlineUserIds())
        assertTrue(user2Frames.isEmpty())

        // Закрытие последней сессии пользователя 1 переводит его в offline и уведомляет пользователя 2
        hub.unregister(1L, user1SessionB)
        assertEquals(setOf(2L), hub.onlineUserIds())
        assertEquals(1, user2Frames.size)
        val offlineEvent = json.decodeFromString<RealtimeEvent>(user2Frames.single())
        assertEquals(RealtimeEvent(type = RealtimeEvent.PRESENCE, userId = 1L, online = false), offlineEvent)
    }

    @Test
    fun `notifyUser removes closed session without failing and disconnectUser cancels sessions`() = runBlocking {
        val hub = RealtimeHub()
        val deadSession = mockk<WebSocketSession>(relaxed = true)
        val deadJob = Job().apply { cancel() }
        every { deadSession.coroutineContext } returns deadJob

        val activeFrames = mutableListOf<String>()
        val activeJob = Job()
        val activeSession = mockSession(activeFrames, activeJob)

        hub.register(2L, activeSession)
        hub.register(1L, deadSession)
        activeFrames.clear()

        hub.notifyUser(1L, RealtimeEvent(type = RealtimeEvent.MESSAGE_NEW, messageId = 10L, peerId = 2L))
        assertFalse(1L in hub.onlineUserIds())
        coVerify(exactly = 0) { deadSession.send(any()) }
        assertEquals(
            RealtimeEvent(type = RealtimeEvent.PRESENCE, userId = 1L, online = false),
            json.decodeFromString<RealtimeEvent>(activeFrames.single()),
        )

        activeFrames.clear()
        hub.notifyUser(2L, RealtimeEvent(type = RealtimeEvent.MESSAGE_NEW, messageId = 10L, peerId = 1L))
        assertEquals(1, activeFrames.size)
        assertEquals(RealtimeEvent.MESSAGE_NEW, json.decodeFromString<RealtimeEvent>(activeFrames.single()).type)

        hub.disconnectUser(2L)
        assertTrue(hub.onlineUserIds().isEmpty())
        assertTrue(activeJob.isCancelled)
    }

    private fun mockSession(captured: MutableList<String>, job: Job = Job()): WebSocketSession {
        val session = mockk<WebSocketSession>(relaxed = true)
        every { session.coroutineContext } returns job
        coEvery { session.send(any()) } answers {
            val frame = firstArg<Frame>()
            if (frame is Frame.Text) {
                captured += frame.readText()
            }
        }
        return session
    }
}
