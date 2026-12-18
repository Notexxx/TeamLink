package ru.teamlink.client

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.OutgoingMessage
import java.util.UUID

internal class ChatHistory(private val api: ChatApi, private val me: Long, private val peer: Long) {
    private val lock = Mutex()
    var messages by mutableStateOf(emptyList<Message>())
        private set
    var more by mutableStateOf(false)
        private set
    var refreshCount by mutableIntStateOf(0)
        private set
    val loaded get() = refreshCount != 0

    suspend fun refresh(target: Long? = null) = lock.withLock {
        val anchor = if (loaded) messages.lastOrNull()?.id ?: 0L else target
        var page = fetch(null)
        val fresh = page.toMutableList()
        while (anchor != null && page.size == HISTORY_PAGE && page.first().id > anchor) {
            page = fetch(page.first().id)
            fresh.addAll(page)
        }
        // При разрыве связи не публикуем частичную историю до получения всех страниц.
        val boundary = messages.firstOrNull()?.id
        if (boundary == null || page.isEmpty() || page.first().id < boundary) more = page.size == HISTORY_PAGE
        messages = (messages + fresh).associateBy { it.id }.values.sortedBy { it.id }
        // После переподключения видимый диапазон может не измениться, а отметку нужно повторить.
        refreshCount++
    }

    private suspend fun fetch(before: Long?): List<Message> {
        val page = api.history(peer, before)
        if (page.any { !it.belongsTo(me, peer) || (before != null && it.id >= before) }) {
            throw ChatFailure("Сервер вернул неверную страницу диалога.")
        }
        return page.sortedBy { it.id }
    }

    suspend fun markRead(through: Long) = lock.withLock {
        fun incoming(row: Message) = row.senderId == peer && !row.read && row.id <= through
        val last = messages.lastOrNull(::incoming) ?: return@withLock false
        api.readMessages(peer, last.id)
        messages = messages.map { if (incoming(it)) it.copy(read = true) else it }
        true
    }

    suspend fun loadMore() = lock.withLock {
        if (!more) return@withLock
        val rows = fetch(messages.first().id)
        messages = (rows + messages).distinctBy { it.id }
        more = rows.size == HISTORY_PAGE
    }
}

internal class ChatDraft(private val peer: Long) {
    var text by mutableStateOf("")
        private set
    private var pending by mutableStateOf<OutgoingMessage?>(null)
    val retry get() = pending != null
    val lengthError get() = messageLengthError(text)
    val canSend get() = text.isNotBlank() && lengthError == null

    fun edit(value: String) {
        text = value
        if (pending?.body != value.trim()) pending = null
    }

    suspend fun submit(api: ChatApi) {
        if (!canSend) return
        val request = pending ?: OutgoingMessage(peer, text.trim(), UUID.randomUUID().toString())
        pending = request
        val saved = api.send(request)
        if (saved.recipientId != peer) throw ChatFailure("Не удалось подтвердить отправку.")
        if (pending == request) edit("")
    }
}
