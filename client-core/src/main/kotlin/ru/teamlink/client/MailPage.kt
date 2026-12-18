package ru.teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.Letter

@Composable
internal fun mailPage(hub: MailState) {
    LaunchedEffect(hub) { hub.reload() }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        hub.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val box = hub.mailbox
            val compact = maxWidth < 700.dp
            val detail = box.letter != null || box.editor != null
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!compact || !detail) {
                    val width = if (compact) Modifier.fillMaxWidth() else Modifier.width(310.dp)
                    Column(width, verticalArrangement = Arrangement.spacedBy(8.dp)) { folderList(hub) }
                }
                if (!compact || detail) {
                    Column(Modifier.weight(1f)) {
                        if (compact) {
                            TextButton(onClick = { box.select(box.folder) }, enabled = !hub.busy) {
                                Text("← К папкам")
                            }
                        }
                        messageBody(hub)
                    }
                }
            }
        }
    }
}

@Composable
private fun folderList(hub: MailState) {
    val box = hub.mailbox
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Почта · ${hub.inbox.count { !it.read }} новых", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = hub::reload, enabled = !hub.busy) { Text("Обновить") }
    }
    Button(onClick = { box.compose() }, enabled = !hub.busy) { Text("Написать письмо") }
    folders(box, !hub.busy)
    if (box.folder == MailFolder.DRAFTS) {
        savedLetters(hub)
    } else {
        val sent = box.folder == MailFolder.SENT
        val rows = if (sent) box.outbox else hub.inbox
        if (rows.isEmpty()) Text("Писем пока нет")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rows, key = { it.id }) { row ->
                letterRow(row, sent, box.editor == null && box.letter?.id == row.id) { hub.openLetter(row.id) }
            }
        }
    }
}

@Composable
private fun messageBody(hub: MailState) {
    val box = hub.mailbox
    val editor = box.editor
    val letter = box.letter
    when {
        editor != null -> key(editor) { composeLetter(hub, editor) }
        letter != null -> showLetter(hub, letter, box::compose)
        box.folder == MailFolder.DRAFTS -> Text("Выберите черновик или напишите новое письмо")
        else -> Text("Выберите письмо или напишите новое")
    }
}

@Composable
private fun folders(box: Mailbox, enabled: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(MailFolder.INBOX, MailFolder.SENT).forEach { folder ->
            FilterChip(
                selected = box.folder == folder,
                onClick = { box.select(folder) },
                enabled = enabled,
                label = { Text(folder.title) },
            )
        }
    }
    FilterChip(
        selected = box.folder == MailFolder.DRAFTS,
        onClick = { box.select(MailFolder.DRAFTS) },
        enabled = enabled,
        label = { Text("Черновики · ${box.drafts.size}") },
    )
}

@Composable
private fun savedLetters(hub: MailState) {
    val box = hub.mailbox
    val drafts = box.drafts
    Text("Черновики хранятся до выхода из аккаунта или закрытия окна.", style = MaterialTheme.typography.bodySmall)
    if (drafts.isEmpty()) Text("Черновиков пока нет")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(drafts, key = { it }) { item ->
            val draft = item.draft
            val names = hub.contacts.filter { it.id in draft.recipients }.joinToString { it.fullName }
            val files = if (draft.files.isEmpty()) "" else " · Файлов ${draft.files.size}"
            val subtitle = names.ifBlank { "Без получателей" } + files
            mailEntry(draft.subject.ifBlank { "Без темы" }, subtitle, box.editor == item) {
                if (!hub.busy) box.resume(item)
            }
        }
    }
}

@Composable
private fun letterRow(row: Letter, sent: Boolean, selected: Boolean, open: () -> Unit) {
    val person = if (sent) row.recipients.joinToString { it.fullName } else row.sender.fullName
    val prefix = if (!sent && !row.read) "●  " else ""
    mailEntry(
        prefix + row.subject,
        "$person · ${messageTime(row.sentAt)}",
        selected,
        click = open,
    )
}

@Composable
private fun showLetter(hub: MailState, item: Letter, reply: (MailDraft) -> Unit) {
    val me = hub.session.user.id
    val download = hub.api.attachments
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(item.subject, style = MaterialTheme.typography.titleLarge)
        Text("От кого — ${item.sender.fullName} · ${messageTime(item.sentAt)}")
        Text("Кому — " + item.recipients.joinToString { it.fullName })
        HorizontalDivider()
        Text(item.body)
        item.files.forEach { attachmentButton(it, hub.busy, download, hub::run) }
        Row {
            listOf(false, true).forEach { all ->
                val audience = item.replyTo(me, all)
                if (!all || audience != item.replyTo(me, false)) {
                    TextButton(onClick = {
                        reply(MailDraft(audience, "Re: ${item.subject.removePrefix("Re: ")}", "", emptyList()))
                    }) { Text(if (all) "Ответить всем" else "Ответить") }
                }
            }
        }
    }
}

@Composable
internal fun mailEntry(title: String, subtitle: String, selected: Boolean, click: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = click,
        color = if (selected) scheme.primaryContainer else scheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
