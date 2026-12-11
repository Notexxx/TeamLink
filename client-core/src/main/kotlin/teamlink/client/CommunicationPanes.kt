package teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ChatPane(
    data: DemoData,
    user: Person,
    contactId: String?,
    focusedMessage: String?,
    busy: Boolean,
    modifier: Modifier,
    onSelect: (String) -> Unit,
    onRead: (String) -> Unit,
    onSend: (String, String, String, () -> Unit) -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    val contacts = data.people.filter {
        it.id != user.id && (it.active || data.messages.any { message -> message.inDialog(user.id, it.id) })
    }.sortedBy { it.name }
    val contact = contacts.find { it.id == contactId } ?: contacts.firstOrNull()
    Row(modifier) {
        Surface(Modifier.width(310.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Личные диалоги", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), label = { Text("Найти коллегу") }, singleLine = true)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val filtered = contacts.filter { it.name.contains(filter.trim(), true) || it.email.contains(filter.trim(), true) }
                    if (filtered.isEmpty()) item { SecondaryText("Коллеги не найдены.") }
                    items(filtered, key = Person::id) { entry ->
                        val unread = data.messages.count { it.senderId == entry.id && it.recipientId == user.id && !it.read }
                        ListCard(entry.id == contact?.id, { onSelect(entry.id) }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                if (unread > 0) CountLabel(unread)
                            }
                            SecondaryText(when {
                                !entry.active -> "Учётная запись заблокирована"
                                data.isOnline(entry.id) -> "В сети"
                                else -> "Не в сети"
                            })
                        }
                    }
                }
            }
        }
        if (contact == null) {
            EmptyPane("Нет диалогов", "", Modifier.weight(1f))
        } else {
            val messages = data.messages.filter { it.inDialog(user.id, contact.id) }
            val unread = messages.count { it.recipientId == user.id && !it.read }
            LaunchedEffect(contact.id, unread, busy) {
                if (unread > 0 && !busy) onRead(contact.id)
            }
            Conversation(contact, user, messages, focusedMessage, busy, Modifier.weight(1f)) { id, body, clear ->
                onSend(contact.id, id, body, clear)
            }
        }
    }
}

@Composable
private fun Conversation(
    contact: Person,
    user: Person,
    messages: List<DirectMessage>,
    focusedMessage: String?,
    busy: Boolean,
    modifier: Modifier,
    onSend: (String, String, () -> Unit) -> Unit,
) {
    var draft by remember(contact.id) { mutableStateOf("") }
    var clientId by remember(contact.id) { mutableStateOf(newId()) }
    var historySize by remember(contact.id) { mutableIntStateOf(50) }
    val focusIndex = messages.indexOfFirst { it.id == focusedMessage }
    val history = messages.takeLast(maxOf(historySize, if (focusIndex >= 0) messages.size - focusIndex else 0))
    val state = androidx.compose.runtime.key(contact.id) { rememberLazyListState() }
    LaunchedEffect(contact.id, focusedMessage, messages.lastOrNull()?.id) {
        if (history.isNotEmpty()) {
            val index = history.indexOfFirst { it.id == focusedMessage }.takeIf { it >= 0 } ?: history.lastIndex
            state.scrollToItem(index + if (history.size < messages.size) 1 else 0)
        }
    }
    Column(modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(contact.name, style = MaterialTheme.typography.headlineSmall)
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state, verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (history.isEmpty()) item { SecondaryText("Здесь появится переписка с коллегой.") }
            if (history.size < messages.size) item(key = "earlier") {
                TextButton({ historySize += 50 }) { Text("Показать предыдущие сообщения") }
            }
            items(history, key = DirectMessage::id) { message ->
                val own = message.senderId == user.id
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (own) Alignment.End else Alignment.Start) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = when {
                            message.id == focusedMessage -> MaterialTheme.colorScheme.primaryContainer
                            own -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainer
                        },
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(message.body)
                            SecondaryText(formatDate(message.sentAt) + if (own) " · " +
                                if (message.read) "Прочитано" else "Отправлено" else "")
                        }
                    }
                }
            }
        }
        if (contact.active) {
            OutlinedTextField(
                draft, { draft = it; clientId = newId() }, Modifier.fillMaxWidth(),
                label = { Text("Сообщение") }, maxLines = 4, enabled = !busy,
            )
            Button({ onSend(clientId, draft) { draft = ""; clientId = newId() } },
                Modifier.align(Alignment.End), enabled = !busy && draft.isNotBlank()) { Text("Отправить") }
        }
    }
}

@Composable
internal fun MailPane(
    data: DemoData,
    user: Person,
    folder: Section,
    letterId: String?,
    busy: Boolean,
    modifier: Modifier,
    onSelect: (String) -> Unit,
    onRead: (String) -> Unit,
    onCompose: (LetterDraft) -> Unit,
    onDownload: (Letter, Attachment) -> Unit,
) {
    val sent = folder == Section.SENT
    val letters = data.letters.filter { if (sent) it.senderId == user.id else user.id in it.recipients }.asReversed()
    val letter = letters.find { it.id == letterId }
    LaunchedEffect(letter, busy) {
        if (!busy && letter != null && !sent && user.id !in letter.readBy) onRead(letter.id)
    }
    Row(modifier) {
        Surface(Modifier.width(310.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(folder.label, style = MaterialTheme.typography.headlineSmall)
                Button({ onCompose(LetterDraft()) }) { Text("+ Написать письмо") }
                HorizontalDivider()
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (letters.isEmpty()) item { SecondaryText("В этой папке пока нет писем.") }
                    items(letters, key = Letter::id) { entry ->
                        ListCard(letter?.id == entry.id, { onSelect(entry.id) }) {
                            if (!sent && user.id !in entry.readBy) SecondaryText("Новое письмо")
                            Text(entry.subject, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            SecondaryText(if (sent) entry.recipients.joinToString { data.personName(it) } else data.personName(entry.senderId))
                            SecondaryText(formatDate(entry.sentAt))
                        }
                    }
                }
            }
        }
        if (letter == null) {
            EmptyPane("Внутренняя почта", "Выберите письмо, чтобы прочитать его.", Modifier.weight(1f))
        } else {
            val activeIds = data.people.filter(Person::active).map(Person::id).toSet()
            val replyTo = if (sent || letter.senderId !in activeIds) emptySet() else setOf(letter.senderId)
            val replyAll = ((letter.recipients + letter.senderId) - user.id).intersect(activeIds)
            val replySubject = if (letter.subject.startsWith("Re:", true)) letter.subject else "Re: ${letter.subject}"
            LazyColumn(Modifier.weight(1f).fillMaxHeight().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(letter.subject, style = MaterialTheme.typography.headlineSmall)
                    PaneLabel("От: ${data.personName(letter.senderId)}")
                    SecondaryText("Кому: ${letter.recipients.joinToString { data.personName(it) }}")
                    SecondaryText(formatDate(letter.sentAt))
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(letter.body)
                }
                items(letter.files, key = Attachment::id) { file ->
                    AttachmentButton(file, !busy) { onDownload(letter, it) }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (replyTo.isNotEmpty()) TextButton({ onCompose(LetterDraft(replyTo, replySubject)) }) { Text("Ответить") }
                        if (replyAll.isNotEmpty() && replyAll != replyTo) {
                            TextButton({ onCompose(LetterDraft(replyAll, replySubject)) }) { Text("Ответить всем") }
                        }
                    }
                }
            }
        }
    }
}

internal data class LetterDraft(val recipients: Set<String> = emptySet(), val subject: String = "")

private data class SearchResult(val title: String, val preview: String, val target: Destination)

@Composable
internal fun SearchPane(
    query: String,
    projects: List<Project>,
    data: DemoData,
    person: Person,
    modifier: Modifier,
    onOpen: (Destination) -> Unit,
) {
    val results = remember(query, projects, data, person.id) {
        if (query.length < 2) emptyMap() else search(query, projects, data, person.id)
    }
    Column(modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Поиск по TeamLink", style = MaterialTheme.typography.headlineSmall)
        when {
            query.length < 2 -> SecondaryText("Введите минимум два символа.")
            results.isEmpty() -> SecondaryText("По запросу «$query» ничего не найдено.")
            else -> {
                SecondaryText("«$query» · результатов: ${results.values.sumOf { it.size }}")
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    results.forEach { (type, group) ->
                        item { PaneLabel(type) }
                        items(group) { item ->
                            ListCard(false, { onOpen(item.target) }) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall)
                                Text(item.preview, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun search(query: String, projects: List<Project>, data: DemoData, userId: String): Map<String, List<SearchResult>> {
    val terms = query.split(Regex("""\s+"""))
    fun matches(vararg fields: String) = terms.all { term -> fields.any { it.contains(term, ignoreCase = true) } }
    val topics = mutableListOf<SearchResult>()
    val comments = mutableListOf<SearchResult>()
    for (project in projects) {
        for (topic in project.topics) {
            val target = Destination(Section.PROJECTS, project.id, topic.id)
            if (matches(topic.title, topic.body)) topics += SearchResult(topic.title, project.title, target)
            for (comment in topic.comments) {
                if (matches(comment.body)) comments += SearchResult(topic.title, comment.body, target.copy(commentId = comment.id))
            }
        }
    }
    val letters = data.letters.filter { it.visibleTo(userId) && matches(it.subject, it.body) }.map {
        val section = if (it.senderId == userId) Section.SENT else Section.INBOX
        SearchResult(it.subject, it.body, Destination(section, itemId = it.id))
    }
    val messages = data.messages.filter { (it.senderId == userId || it.recipientId == userId) && matches(it.body) }.map {
        val contact = if (it.senderId == userId) it.recipientId else it.senderId
        SearchResult(data.personName(contact), it.body, Destination(Section.CHAT, itemId = contact, commentId = it.id))
    }
    return linkedMapOf("Темы" to topics, "Комментарии" to comments, "Письма" to letters, "Сообщения" to messages)
        .filterValues { it.isNotEmpty() }
}
