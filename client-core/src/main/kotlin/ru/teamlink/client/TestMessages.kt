package ru.teamlink.client

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import kotlin.time.Clock

internal class TestMessages(private val people: () -> List<Contact>) {
    private val saved = mutableMapOf<Pair<Long, String>, Message>()
    private val version = MutableStateFlow(0)

    fun dialog(user: CurrentUser, valid: () -> Boolean): ChatApi = object : ChatApi {
        override val events = version.map { LiveEvent.Refresh }

        override suspend fun contacts(): List<Contact> {
            if (!valid()) throw ChatFailure("Войдите заново.", expired = true)
            return people().filter { it.id != user.id }
        }

        override suspend fun history(peer: Long, before: Long?): List<Message> {
            verify(peer)
            return saved.values.filter {
                it.belongsTo(user.id, peer) && (before == null || it.id < before)
            }.takeLast(HISTORY_PAGE)
        }

        override suspend fun send(message: OutgoingMessage): Message {
            verify(message.recipientId)
            val key = user.id to message.clientId
            saved[key]?.let { return it }
            val id = saved.size + 1L
            val row = Message(id, user.id, message.recipientId, message.body, Clock.System.now())
            saved[key] = row
            version.value++
            return row
        }

        private suspend fun verify(peer: Long) {
            if (contacts().none { it.id == peer }) throw ChatFailure("Собеседник недоступен.")
        }
    }
}
