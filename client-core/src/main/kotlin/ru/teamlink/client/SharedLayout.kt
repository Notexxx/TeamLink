package ru.teamlink.client

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Message
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ResultKind
import java.io.IOException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

internal class SharedLayout(
    api: DesktopApi,
    private val session: ClientSession,
    private val projects: ProjectNavigator?,
    private val logout: () -> Unit,
) : Screen(api) {
    private val chat = api.chat(session)
    private val drafts = mutableMapOf<Long, ChatDraft>()
    private var contacts by mutableStateOf(emptyList<Contact>())
    private var peer by mutableStateOf<Long?>(null)
    private val client = api
    private var page by mutableStateOf(Panel.WORKSPACE)
    private var query by mutableStateOf("")
    private var retry by mutableStateOf<Int?>(null)
    private var error by mutableStateOf<String?>(null)
    private var history by mutableStateOf<ChatHistory?>(null)
    private var focus by mutableStateOf<Long?>(null)
    private var sending by mutableStateOf(false)

    @Composable
    internal fun layout(workspace: @Composable () -> Unit) {
        val scope = rememberCoroutineScope()
        val mail = remember { MailState(client, session, scope, logout) }
        val search = remember { SearchHub(client, session, logout, ::openProject) { route(it, mail) } }
        val notices = remember { NoticeState(client.notices, session, scope, logout, search::open) }
        desktopAlerts(notices)
        observe(notices, mail)
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Panel.entries.forEach { tab ->
                    val count = tab.unread(contacts, notices, mail)
                    FilterChip(
                        page == tab,
                        {
                            search.back()
                            page = tab
                        },
                        { Text(if (count > 0) "${tab.label} · $count" else tab.label) },
                        enabled = !sending && !mail.busy,
                    )
                }
            }
            Box(Modifier.weight(1f)) {
                when (page) {
                    Panel.SEARCH -> search.content { searchPage(search) }
                    Panel.CHAT -> Content()
                    Panel.MAIL -> mailPage(mail)
                    Panel.NOTICES -> search.content { noticePage(notices) }
                    Panel.PROFILE -> profilePanel(client.profile, session, logout)
                    Panel.WORKSPACE -> workspace()
                }
            }
        }
    }

    @Composable
    private fun observe(notices: NoticeState, mail: MailState) {
        LaunchedEffect(session) {
            notices.reload()
            request { refreshContacts() }
            mail.refreshInbox()
            chat.events.collect { event ->
                retry = (event as? LiveEvent.Retry)?.seconds
                if (event == LiveEvent.Refresh) {
                    notices.reload()
                    if (page == Panel.CHAT) reload() else request { refreshContacts() }
                    if (page == Panel.MAIL) mail.reload() else mail.refreshInbox()
                }
            }
        }
    }

    private fun openProject(project: ProjectDto) {
        val navigator = projects ?: throw ProjectFailure("Откройте этот проект в TeamLink Workspace.")
        navigator.openProject(project)
        page = Panel.WORKSPACE
    }

    private fun route(target: Destination, mail: MailState) {
        when (target.kind) {
            ResultKind.MAIL -> {
                mail.openLetter(target.id)
                page = Panel.MAIL
            }

            ResultKind.MESSAGE -> {
                val person = target.peerId ?: return
                peer = person
                focus = target.id
                history = ChatHistory(chat, session.user.id, person)
                page = Panel.CHAT
            }

            else -> Unit
        }
    }

    @Composable
    override fun Content() {
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { reload() }
        Row(Modifier.fillMaxSize()) {
            directory()
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        contacts.find { it.id == peer }?.fullName ?: "Выберите собеседника",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(onClick = { scope.launch { reload() } }) { Text("Обновить") }
                    TextButton(onClick = logout) { Text("Выйти") }
                }
                retry?.let { Text("Связь прервана. Повторное подключение через $it с.") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val current = history
                val id = peer
                if (id != null && current != null) {
                    key(id) { conversation(current, drafts.getOrPut(id) { ChatDraft(id) }) }
                }
            }
        }
    }

    @Composable
    private fun directory() {
        val scope = rememberCoroutineScope()
        val filtered = contacts.filter {
            it.fullName.contains(query.trim(), true) || it.email.contains(query.trim(), true)
        }
        LazyColumn(Modifier.width(270.dp).background(panel).padding(12.dp)) {
            item {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Найти сотрудника") })
                if (filtered.isEmpty()) Text("Нет доступных контактов", Modifier.padding(12.dp))
            }
            items(filtered, key = { it.id }) { contact ->
                Surface(
                    onClick = {
                        peer = contact.id
                        focus = null
                        val dialog = ChatHistory(chat, session.user.id, contact.id)
                        history = dialog
                        scope.launch { request { dialog.refresh() } }
                    },
                    enabled = !sending,
                    color = if (contact.id == peer) Color.White else panel,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(contact.fullName, style = MaterialTheme.typography.titleSmall)
                        Text(contact.email, style = MaterialTheme.typography.bodySmall)
                        if (contact.unread > 0) Text("Непрочитанных · ${contact.unread}")
                        Text(if (contact.online) "В сети" else "Не в сети", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    @Composable
    private fun conversation(dialog: ChatHistory, draft: ChatDraft) {
        val list = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val rows = dialog.messages
        val visible = list.layoutInfo.visibleItemsInfo.lastOrNull()?.key as? Long
        val minimized = localMinimizedWindow.current != null
        LaunchedEffect(dialog, visible, minimized, dialog.refreshCount) {
            if (!minimized && visible != null) {
                request { if (dialog.markRead(visible)) refreshContacts() }
            }
        }
        LaunchedEffect(rows.lastOrNull()?.id) {
            if (rows.isNotEmpty()) {
                val index = rows.indexOfFirst { it.id == focus }
                list.scrollToItem(if (index >= 0) index else rows.lastIndex)
                focus = null
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (dialog.more) {
                TextButton(onClick = { scope.launch { request { dialog.loadMore() } } }) {
                    Text("Загрузить предыдущие")
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
                if (rows.isEmpty() && dialog.loaded) item { Text("Начните диалог") }
                items(rows, key = { it.id }) { row -> bubble(row, row.senderId == session.user.id) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    draft.text,
                    draft::edit,
                    Modifier.weight(1f),
                    enabled = !sending,
                    isError = draft.lengthError != null,
                    maxLines = MESSAGE_LINES,
                    label = { Text("Сообщение") },
                )
                Button(
                    onClick = { scope.launch { send(dialog, draft) } },
                    enabled = !sending && draft.canSend && dialog.loaded,
                ) { Text(if (draft.retry) "Повторить" else "Отправить") }
            }
            draft.lengthError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }

    private suspend fun send(dialog: ChatHistory, draft: ChatDraft) {
        if (sending || !draft.canSend) return
        sending = true
        try {
            request {
                draft.submit(chat)
                dialog.refresh()
            }
        } finally {
            sending = false
        }
    }

    private suspend fun refreshContacts() {
        contacts = chat.contacts().filterNot { it.id == session.user.id }
    }

    private suspend fun reload() = request {
        refreshContacts()
        if (contacts.none { it.id == peer }) {
            peer = null
            history = null
        }
        history?.refresh(focus)
    }

    private suspend fun request(action: suspend () -> Unit) {
        error = null
        try {
            action()
        } catch (failure: ChatFailure) {
            currentCoroutineContext().ensureActive()
            if (failure.forbidden) {
                peer = null
                history = null
            }
            if (failure.expired) logout() else error = failure.message
        } catch (_: IOException) {
            error = "Не удалось связаться с сервером. Повторите попытку."
        }
    }
}

@Composable
private fun bubble(row: Message, own: Boolean) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = if (own) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        val color = if (own) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f) else panel
        Column(Modifier.widthIn(max = 440.dp).background(color, MaterialTheme.shapes.medium).padding(12.dp)) {
            Text(row.body)
            val receipt = if (own && row.read) "  ·  прочитано" else ""
            Text(messageTime(row.sentAt) + receipt, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private enum class Panel(val label: String) {
    WORKSPACE("Рабочая область"),
    SEARCH("Поиск"),
    CHAT("Сообщения"),
    MAIL("Почта"),
    NOTICES("Уведомления"),
    PROFILE("Профиль"),
}

private fun Panel.unread(contacts: List<Contact>, notices: NoticeState, mail: MailState) = when (this) {
    Panel.CHAT -> contacts.sumOf { it.unread }
    Panel.MAIL -> mail.inbox.count { !it.read }
    Panel.NOTICES -> notices.notices.count { !it.read }
    else -> 0
}

private const val MESSAGE_LINES = 5
private val panel = Color(0xFFF3F6FB)
private val stamp = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())

internal fun messageTime(time: Instant): String = stamp.format(time.toJavaInstant())
