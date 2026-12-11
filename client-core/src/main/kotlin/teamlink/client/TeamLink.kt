package teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.awt.SystemTray
import java.nio.file.Path

fun launchTeamLink(kind: ClientKind) = application {
    val state = rememberWindowState(width = 1320.dp, height = 750.dp)
    val color = kind.brandColor
    val icon = remember { TeamLinkIcon(color) }
    val tray = rememberTrayState()
    if (remember { SystemTray.isSupported() }) {
        Tray(icon, state = tray, tooltip = kind.title, onAction = { state.isMinimized = false }, menu = {
            Item("Открыть", onClick = { state.isMinimized = false })
            Item("Выйти", onClick = ::exitApplication)
        })
    }
    Window(title = kind.title, icon = icon, onCloseRequest = ::exitApplication, state = state) {
        window.minimumSize = Dimension(1080, 620)
        TeamLinkTheme(kind) {
            TeamLinkScreen(
                kind,
                pickFiles = { chooseAttachments(window) },
                downloadPath = { chooseDownload(window, it) },
                onNotice = { notice ->
                    if (state.isMinimized && SystemTray.isSupported()) {
                        tray.sendNotification(Notification(kind.title, notice.title))
                    }
                },
            )
        }
    }
}

@Composable
internal fun TeamLinkTheme(kind: ClientKind, content: @Composable () -> Unit) {
    val color = kind.brandColor
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = color,
            background = Color(0xFFF0F4FA),
            surface = Color.White,
            surfaceContainerLow = Color(0xFFF8FAFD),
            surfaceContainer = Color(0xFFEFF3F8),
            secondaryContainer = if (kind == ClientKind.MANAGER) Color(0xFFDFEBFF) else Color(0xFFD8F2E6),
            onSecondaryContainer = Color(0xFF18243A),
            onSurface = Color(0xFF18243A),
            onSurfaceVariant = Color(0xFF49566B),
            outline = Color(0xFF748298),
            outlineVariant = Color(0xFFDCE3ED),
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
    }
}

private val ClientKind.brandColor: Color
    get() = if (this == ClientKind.MANAGER) Color(0xFF2456A6) else Color(0xFF167456)

private class TeamLinkIcon(private val color: Color) : Painter() {
    override val intrinsicSize = Size(32f, 32f)

    override fun DrawScope.onDraw() {
        val unit = size.minDimension / 32
        drawRoundRect(color, cornerRadius = CornerRadius(8 * unit))
        drawLine(Color.White, Offset(12 * unit, 20 * unit), Offset(20 * unit, 12 * unit), 2 * unit)
        drawCircle(Color.White, 4 * unit, Offset(11 * unit, 21 * unit), style = Stroke(2 * unit))
        drawCircle(Color.White, 4 * unit, Offset(21 * unit, 11 * unit), style = Stroke(2 * unit))
    }
}

private sealed interface Form {
    data class ProjectForm(val project: Project? = null) : Form
    data class TopicForm(val projectId: String, val topic: Topic? = null) : Form
    data class Manage(val projectId: String, val action: Management) : Form
    data class Archive(val projectId: String) : Form
    data class EditComment(val projectId: String, val topicId: String, val comment: Comment) : Form
    data class Write(val draft: LetterDraft) : Form
    data class Account(val person: Person?) : Form
    data class Transfer(val project: Project) : Form
    data object Profile : Form
}

@Composable
internal fun TeamLinkScreen(
    kind: ClientKind,
    pickFiles: () -> List<Path>,
    downloadPath: (String) -> Path?,
    onNotice: (Notice) -> Unit,
    store: DemoStore = remember { DemoStore() },
) {
    val scope = rememberCoroutineScope()
    var sessionId by remember { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<DemoData?>(null) }
    var destination by remember { mutableStateOf(Destination(Section.PROJECTS)) }
    var selectedProjectId by remember { mutableStateOf<String?>(null) }
    var form by remember { mutableStateOf<Form?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var storeError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var showArchive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(store) {
        while (true) {
            if (!busy) {
                val previous = data
                try {
                    val updated = withContext(Dispatchers.IO) { store.read() }
                    if (!busy) {
                        val before = previous?.notices.orEmpty().mapTo(hashSetOf(), Notice::id)
                        updated.notices.lastOrNull { it.userId == sessionId && !it.read && it.id !in before }?.let(onNotice)
                        data = updated
                        storeError = false
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    storeError = true
                }
            }
            delay(700)
        }
    }

    LaunchedEffect(sessionId) {
        val userId = sessionId ?: return@LaunchedEffect
        val sessionKey = newId()
        try {
            while (true) {
                withContext(Dispatchers.IO) { runCatching { store.renewSession(userId, sessionKey) } }
                delay(2_500)
            }
        } finally {
            withContext(Dispatchers.IO + NonCancellable) { runCatching { store.closeSession(sessionKey) } }
        }
    }

    fun <T> perform(action: () -> T, clearError: Boolean = true, onSuccess: (T) -> Unit = {}) {
        if (busy) return
        busy = true
        if (clearError) error = null
        scope.launch {
            try {
                val (result, updated) = withContext(Dispatchers.IO) { action() to store.read() }
                data = updated
                onSuccess(result)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "Проверьте введённые данные."
            } catch (_: Exception) {
                error = "Не удалось выполнить операцию с локальными данными."
            } finally {
                busy = false
            }
        }
    }

    val snapshot = data
    if (snapshot == null) {
        if (storeError) ErrorBanner("Не удалось открыть локальные данные. Повторяем попытку…")
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }

    val manager = kind == ClientKind.MANAGER
    val person = snapshot.people.find { it.id == sessionId && it.active && (!manager || it.role != Role.EXECUTOR) }
    fun resetSession() {
        sessionId = null
        destination = Destination(Section.PROJECTS)
        selectedProjectId = null
        form = null
        error = null
        showArchive = false
        query = ""
    }
    if (person == null) {
        LaunchedEffect(sessionId) { if (sessionId != null) resetSession() }
        DemoSignIn(kind, snapshot.people.filter(Person::active), denied = sessionId != null) {
            resetSession()
            sessionId = it.id
            if (manager && it.role == Role.ADMIN) destination = Destination(Section.ADMIN)
        }
        return
    }

    val availableProjects = snapshot.visibleProjects(kind, person)
    val projects = availableProjects.filter { it.archived == showArchive }
    val project = projects.find { it.id == selectedProjectId } ?: projects.firstOrNull()
    val topic = project?.topics?.find { it.id == destination.itemId } ?:
        project?.topics?.maxByOrNull { java.time.Instant.parse(it.lastActivity) }
    val owned = manager && person.role == Role.MANAGER && project?.ownerId == person.id
    val notices = snapshot.notices.filter { it.userId == person.id }.asReversed()
    val section = destination.section

    fun showForm(next: Form?) {
        form = next
        error = null
    }

    fun navigate(target: Destination) {
        if (target.section == Section.PROJECTS && target.projectId != null) {
            val entry = availableProjects.find { it.id == target.projectId }
            if (entry == null) {
                error = "Проект недоступен в этом клиенте."
                return
            }
            selectedProjectId = entry.id
            showArchive = entry.archived
        }
        destination = target
    }

    fun saveFile(target: Destination, attachment: Attachment) {
        if (busy) return
        downloadPath(attachment.name)?.let { path ->
            perform({ store.download(person, target, attachment.id, path) })
        }
    }

    fun openNotice(notice: Notice) {
        if (busy) return
        perform({ store.readNotices(person, notice.id) }) { navigate(notice.destination) }
    }

    Column(Modifier.fillMaxSize()) {
        AppHeader(kind, person, query, notices, busy,
            onQuery = {
                query = it
                if (it.isNotBlank() || section == Section.SEARCH) destination = Destination(Section.SEARCH)
            },
            onNotice = ::openNotice,
            onReadAll = { perform({ store.readNotices(person) }) },
            onProfile = { showForm(Form.Profile) },
            onLogout = ::resetSession,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (storeError || (error != null && form == null)) {
            ErrorBanner(if (storeError) "Не удалось обновить локальные данные. Повторяем попытку…" else error.orEmpty())
        }
        Row(Modifier.fillMaxSize()) {
            NavigationPane(
                kind, person, snapshot, section, projects, project, showArchive,
                Modifier.width(228.dp).fillMaxHeight(),
                onNavigate = { if (!busy) navigate(it) },
                onArchiveFilter = {
                    if (!busy) {
                        showArchive = !showArchive
                        selectedProjectId = null
                        destination = Destination(Section.PROJECTS)
                    }
                },
                onNewProject = { if (!busy) showForm(Form.ProjectForm()) },
                onManage = { action -> if (!busy && project != null) showForm(Form.Manage(project.id, action)) },
            )
            when (section) {
                Section.PROJECTS -> if (project == null) {
                    EmptyPane(
                        if (showArchive) "Архив пуст" else "Проектов пока нет",
                        when {
                            showArchive -> "Сюда попадают архивные проекты."
                            manager -> "Создайте проект и добавьте участников."
                            else -> "Проект появится здесь, когда менеджер добавит вас в команду."
                        },
                        Modifier.weight(1f),
                    )
                } else {
                    TopicsPane(
                        project, topic?.id, snapshot, owned, Modifier.width(338.dp).fillMaxHeight(),
                        onTopic = { if (!busy) navigate(Destination(Section.PROJECTS, project.id, it)) },
                        onNewTopic = { if (!busy) showForm(Form.TopicForm(project.id)) },
                        onEdit = { if (!busy) showForm(Form.ProjectForm(project)) },
                        onArchive = { if (!busy) showForm(Form.Archive(project.id)) },
                    )
                    if (topic == null) {
                        EmptyPane("В проекте ещё нет тем", "", Modifier.weight(1f))
                    } else key(project.id, topic.id) {
                        DiscussionPane(
                            project, topic, owned && !project.archived, !manager,
                            snapshot, person, destination.commentId, busy, Modifier.weight(1f).fillMaxHeight(),
                            onChangeCategory = { label -> perform({ store.setTopicCategory(person, project.id, topic.id, label) }) },
                            onEditTopic = { showForm(Form.TopicForm(project.id, topic)) },
                            onToggleStatus = { perform({ store.setTopicStatus(person, project.id, topic.id, !topic.closed) }) },
                            onPickFiles = pickFiles,
                            onComment = { body, paths, clear -> perform({ store.addComment(person, project.id, topic.id, body, paths) }) { clear() } },
                            onDownload = { saveFile(Destination(Section.PROJECTS, project.id, topic.id), it) },
                            onEditComment = { showForm(Form.EditComment(project.id, topic.id, it)) },
                            onOpenTopic = { if (!busy) navigate(Destination(Section.PROJECTS, project.id, it)) },
                        )
                    }
                }
                Section.CHAT -> ChatPane(
                    snapshot, person, destination.itemId, destination.commentId, busy, Modifier.weight(1f).fillMaxHeight(),
                    onSelect = { if (!busy) navigate(Destination(Section.CHAT, itemId = it)) },
                    onRead = { perform({ store.readDialog(person, it) }, clearError = false) },
                    onSend = { contactId, id, body, clear -> perform({ store.sendMessage(person, contactId, id, body) }) { clear() } },
                )
                Section.INBOX, Section.SENT -> MailPane(
                    snapshot, person, section, destination.itemId, busy, Modifier.weight(1f).fillMaxHeight(),
                    onSelect = { if (!busy) navigate(Destination(section, itemId = it)) },
                    onRead = { perform({ store.readLetter(person, it) }, clearError = false) },
                    onCompose = { if (!busy) showForm(Form.Write(it)) },
                    onDownload = { letter, attachment -> saveFile(Destination(section, itemId = letter.id), attachment) },
                )
                Section.SEARCH -> SearchPane(query.trim(), availableProjects, snapshot, person,
                    Modifier.weight(1f).fillMaxHeight(), onOpen = { if (!busy) navigate(it) })
                Section.ADMIN -> if (manager && person.role == Role.ADMIN) AdminPane(
                    snapshot, busy, Modifier.weight(1f).fillMaxHeight(),
                    onAccount = { showForm(Form.Account(it)) }, onTransfer = { showForm(Form.Transfer(it)) },
                ) else EmptyPane("Раздел недоступен", "", Modifier.weight(1f))
            }
        }
    }

    val close = { showForm(null) }
    when (val current = form) {
        is Form.ProjectForm -> ProjectDialog(current.project, busy, error, close) { title, description ->
            val edited = current.project
            if (edited == null) {
                perform({ store.addProject(person, title, description) }) { id ->
                    showArchive = false
                    selectedProjectId = id
                    destination = Destination(Section.PROJECTS, id)
                    close()
                }
            } else perform({ store.editProject(person, edited.id, title, description) }) { close() }
        }
        is Form.TopicForm -> availableProjects.find { it.id == current.projectId }?.let { entry ->
            TopicDialog(entry, current.topic, busy, error, close) { title, body, label ->
                val edited = current.topic
                if (edited == null) {
                    perform({ store.addTopic(person, entry.id, title, body, label) }) { id ->
                        navigate(Destination(Section.PROJECTS, entry.id, id))
                        close()
                    }
                } else perform({ store.editTopic(person, entry.id, edited.id, title, body, label) }) { close() }
            }
        }
        is Form.Manage -> availableProjects.find { it.id == current.projectId }?.let { entry ->
            when (current.action) {
                Management.SUMMARY -> SummaryDialog(entry, close)
                Management.MEMBERS -> MembersDialog(entry, snapshot, busy, error, close) { member, included ->
                    perform({ store.setMember(person, entry.id, member.id, included) })
                }
                Management.CATEGORIES -> CategoriesDialog(entry, busy, error, close) { id, name, color, clear ->
                    perform({ store.saveCategory(person, entry.id, id, name, color) }) { clear() }
                }
            }
        }
        is Form.Archive -> availableProjects.find { it.id == current.projectId }?.let { entry ->
            val action = if (entry.archived) "Восстановить" else "Архивировать"
            FormDialog("$action проект?", busy, error, close, action, onSubmit = {
                perform({ store.setArchived(person, entry.id, !entry.archived) }) { close() }
            }) { Text("«${entry.title}»") }
        }
        is Form.EditComment -> {
            var body by remember(current.comment.id) { mutableStateOf(current.comment.body) }
            FormDialog("Редактировать комментарий", busy, error, close, onSubmit = {
                perform({ store.editComment(person, current.projectId, current.topicId, current.comment.id, body) }) { close() }
            }) { Field(body, { body = it }, "Комментарий", busy, lines = 3) }
        }
        is Form.Write -> WriteLetterDialog(
            current.draft, snapshot.people.filter { it.id != person.id && it.active }, busy, error, close,
            pickFiles = pickFiles,
            send = { to, subject, body, files ->
                perform({ store.sendLetter(person, to, subject, body, files) }) {
                    destination = Destination(Section.SENT)
                    close()
                }
            },
        )
        is Form.Account -> AccountDialog(current.person, person, busy, error, close) { name, email, role, active ->
            perform({ store.saveAccount(person, current.person?.id, name, email, role, active) }) { close() }
        }
        is Form.Transfer -> TransferDialog(current.project, snapshot, busy, error, close) { id ->
            perform({ store.transferProject(person, current.project.id, id) }) { close() }
        }
        Form.Profile -> ProfileDialog(person, busy, error, close) { name, position, email ->
            perform({ store.saveProfile(person, name, position, email) }) { close() }
        }
        null -> Unit
    }
}

@Composable
private fun DemoSignIn(kind: ClientKind, people: List<Person>, denied: Boolean, onSignIn: (Person) -> Unit) {
    var pickedId by remember { mutableStateOf<String?>(null) }
    var showDenied by remember { mutableStateOf(denied) }
    val picked = people.find { it.id == pickedId } ?: people.firstOrNull {
        it.role == if (kind == ClientKind.MANAGER) Role.MANAGER else Role.EXECUTOR
    } ?: people.firstOrNull()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 6.dp) {
                Column(Modifier.width(405.dp).padding(30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ProductIcon()
                    Text(kind.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text("Вход в демонстрационный режим", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (picked != null) ChoiceMenu(
                        picked.name, people, { "${it.name} · ${it.role.label}" },
                        onSelect = { pickedId = it.id; showDenied = false },
                    )
                    if (picked != null) {
                        SecondaryText("${picked.email} · ${picked.role.label}")
                        Button({
                            if (kind == ClientKind.MANAGER && picked.role == Role.EXECUTOR) showDenied = true else onSignIn(picked)
                        }, Modifier.fillMaxWidth()) { Text("Войти") }
                    } else SecondaryText("Нет активных демо-профилей.")
                    if (showDenied) {
                        Text(if (denied) "Сеанс завершён. Выберите доступную учётную запись."
                            else "Для этой роли используйте TeamLink Workspace.", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppHeader(
    kind: ClientKind,
    person: Person,
    query: String,
    notices: List<Notice>,
    busy: Boolean,
    onQuery: (String) -> Unit,
    onNotice: (Notice) -> Unit,
    onReadAll: () -> Unit,
    onProfile: () -> Unit,
    onLogout: () -> Unit,
) {
    var alertsOpen by remember { mutableStateOf(false) }
    var profileOpen by remember { mutableStateOf(false) }
    val unread = notices.count { !it.read }
    Surface(color = MaterialTheme.colorScheme.primary, contentColor = Color.White) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            ProductIcon()
            Column(Modifier.width(177.dp)) {
                Text(kind.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Демо-режим", style = MaterialTheme.typography.bodySmall, color = Color(0xFFE6EEFA))
            }
            OutlinedTextField(
                query, onQuery, Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                placeholder = { Text("Поиск в TeamLink", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface, unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    focusedBorderColor = Color.White, unfocusedBorderColor = Color.White,
                ),
                trailingIcon = if (query.isNotEmpty()) ({ TextButton({ onQuery("") }) { Text("Очистить") } }) else null,
            )
            Box {
                TextButton({ alertsOpen = true }, enabled = !busy) {
                    Text("Уведомления" + if (unread > 0) " ($unread)" else "", color = Color.White)
                }
                DropdownMenu(alertsOpen, { alertsOpen = false }, Modifier.width(340.dp).heightIn(max = 360.dp)) {
                    if (notices.isEmpty()) DropdownMenuItem(text = { Text("Уведомлений пока нет") }, onClick = {}, enabled = false)
                    if (unread > 0) {
                        DropdownMenuItem(text = { Text("Отметить все прочитанными") }, onClick = { alertsOpen = false; onReadAll() })
                        HorizontalDivider()
                    }
                    notices.forEach { notice ->
                        DropdownMenuItem(text = {
                            Column {
                                Text(notice.title, fontWeight = if (notice.read) FontWeight.Normal else FontWeight.SemiBold)
                                SecondaryText(formatDate(notice.createdAt))
                            }
                        }, onClick = { alertsOpen = false; onNotice(notice) })
                    }
                }
            }
            Box {
                TextButton({ profileOpen = true }, Modifier.widthIn(max = 170.dp), enabled = !busy) {
                    Text(person.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(profileOpen, { profileOpen = false }) {
                    DropdownMenuItem(text = { Text("Профиль") }, onClick = { profileOpen = false; onProfile() })
                    DropdownMenuItem(text = { Text("Выйти") }, onClick = { profileOpen = false; onLogout() })
                }
            }
        }
    }
}

@Composable
private fun ProductIcon() {
    val color = MaterialTheme.colorScheme.primary
    Surface(color = Color.White, shape = RoundedCornerShape(9.dp)) {
        androidx.compose.foundation.Image(remember(color) { TeamLinkIcon(color) }, null, Modifier.size(36.dp).padding(3.dp))
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer) {
        Text(message, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

private fun chooseAttachments(owner: Frame): List<Path> {
    val dialog = FileDialog(owner, "Прикрепить файлы", FileDialog.LOAD)
    return try {
        dialog.isMultipleMode = true
        dialog.isVisible = true
        dialog.files.map { it.toPath() }
    } finally {
        dialog.dispose()
    }
}

private fun chooseDownload(owner: Frame, name: String): Path? {
    val dialog = FileDialog(owner, "Сохранить вложение", FileDialog.SAVE)
    return try {
        dialog.file = name
        dialog.isVisible = true
        dialog.file?.let { Path.of(dialog.directory, it) }
    } finally {
        dialog.dispose()
    }
}
