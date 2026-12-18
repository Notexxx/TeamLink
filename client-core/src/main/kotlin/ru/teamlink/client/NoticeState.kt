package ru.teamlink.client

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Notice
import java.io.IOException

internal class NoticeState(
    private val api: NoticeApi,
    private val session: ClientSession,
    private val scope: CoroutineScope,
    private val logout: () -> Unit,
    private val route: (Destination) -> Unit,
) {
    val notifications = NotificationFilters()
    private val lock = Mutex()
    var notices by mutableStateOf(emptyList<Notice>())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set

    fun reload() = run {
        notices = api.list(session)
        loaded = true
    }

    fun open(item: Notice) {
        route(item.target)
        if (!item.read) run { mark(setOf(item.id)) }
    }

    suspend fun mark(ids: Set<Long>) {
        api.mark(session, ids)
        notices = notices.map { if (it.id in ids) it.copy(read = true) else it }
    }

    fun run(action: suspend () -> Unit) {
        scope.launch { lock.withLock { request(action) } }
    }

    private suspend fun request(action: suspend () -> Unit) {
        busy = true
        error = null
        try {
            action()
        } catch (issue: ProjectFailure) {
            currentCoroutineContext().ensureActive()
            if (issue.expired) logout() else error = issue.reason
        } catch (_: IOException) {
            error = "Не удалось обновить уведомления."
        } finally {
            busy = false
        }
    }
}
