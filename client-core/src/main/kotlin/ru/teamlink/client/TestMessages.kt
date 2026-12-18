package ru.teamlink.client

import kotlinx.coroutines.flow.map
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.model.NotificationType
import kotlin.time.Clock

internal class TestMessages(private val feed: TestNotices, private val people: () -> List<Contact>) {
    private val saved = mutableMapOf<Pair<Long, String>, Message>()

    fun dialog(user: CurrentUser, valid: () -> Boolean): ChatApi = object : ChatApi {
        override val events = feed.revision.map { LiveEvent.Refresh }

        override suspend fun contacts(): List<Contact> {
            if (!valid()) throw ChatFailure("Войдите заново.", expired = true)
            val counts = saved.values.filter { !it.read && it.recipientId == user.id }.groupingBy { it.senderId }
                .eachCount()
            return people().filter { it.id != user.id }.map { it.copy(unread = counts[it.id] ?: 0) }
        }

        override suspend fun readMessages(peer: Long, through: Long) {
            verify(peer)
            val unread = saved.filterValues {
                !it.read && it.id <= through && it.senderId == peer && it.recipientId == user.id
            }
            unread.forEach { (key, row) -> saved[key] = row.copy(read = true) }
            if (unread.isNotEmpty()) feed.revision.value++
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
            val target = Destination(ResultKind.MESSAGE, id, peerId = user.id)
            val label = "Сообщение от ${user.fullName}"
            feed.emit(message.recipientId, NotificationType.MESSAGE_RECEIVED, label, target)
            return row
        }

        private suspend fun verify(peer: Long) {
            if (contacts().none { it.id == peer }) throw ChatFailure("Собеседник недоступен.")
        }
    }
}
