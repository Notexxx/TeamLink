package ru.teamlink.server.messaging

import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

interface RealtimePublisher {
    fun onlineUserIds(): Set<Long>
    suspend fun notifyUser(userId: Long, event: RealtimeEvent)
}

/**
 * Потокобезопасный реестр активных WebSocket-сессий для доставки live-событий и статуса «в сети».
 */
class RealtimeHub(
    private val json: Json = Json { encodeDefaults = false },
) : RealtimePublisher {
    private val sessions = ConcurrentHashMap<Long, MutableSet<WebSocketSession>>()

    override fun onlineUserIds(): Set<Long> = sessions.keys.toSet()

    suspend fun register(userId: Long, session: WebSocketSession) {
        var becameOnline = false
        sessions.compute(userId) { _, existing ->
            val set = existing ?: ConcurrentHashMap.newKeySet()
            val wasEmpty = set.isEmpty()
            set.add(session)
            becameOnline = wasEmpty && set.isNotEmpty()
            set
        }
        if (becameOnline) {
            broadcastExcept(
                excludedUserId = userId,
                event = RealtimeEvent(type = RealtimeEvent.PRESENCE, userId = userId, online = true),
            )
        }
    }

    suspend fun unregister(userId: Long, session: WebSocketSession) {
        var becameOffline = false
        sessions.computeIfPresent(userId) { _, set ->
            set.remove(session)
            if (set.isEmpty()) {
                becameOffline = true
                null
            } else {
                set
            }
        }
        if (becameOffline) {
            broadcastExcept(
                excludedUserId = userId,
                event = RealtimeEvent(type = RealtimeEvent.PRESENCE, userId = userId, online = false),
            )
        }
    }

    fun disconnectUser(userId: Long) {
        val removed = sessions.remove(userId) ?: return
        removed.toList().forEach { session ->
            session.cancel()
        }
    }

    override suspend fun notifyUser(userId: Long, event: RealtimeEvent) {
        val targets = sessions[userId]?.toList().orEmpty()
        if (targets.isEmpty()) return
        val payload = json.encodeToString(event)
        targets.forEach { session ->
            deliver(userId, session, payload)
        }
    }

    suspend fun broadcastExcept(excludedUserId: Long, event: RealtimeEvent) {
        val payload = json.encodeToString(event)
        sessions.entries.toList().forEach { (userId, userSessions) ->
            if (userId != excludedUserId) {
                userSessions.toList().forEach { session ->
                    deliver(userId, session, payload)
                }
            }
        }
    }

    private suspend fun deliver(userId: Long, session: WebSocketSession, payload: String) {
        if (!session.isActive) {
            unregister(userId, session)
            return
        }
        val result = runCatching { session.send(Frame.Text(payload)) }
        if (result.isFailure) {
            currentCoroutineContext().ensureActive()
            unregister(userId, session)
        }
    }
}
