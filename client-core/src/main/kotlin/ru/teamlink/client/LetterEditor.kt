package ru.teamlink.client

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.FILE_LIMIT

@Composable
internal fun composeLetter(hub: MailState, item: LetterEditor) {
    var draft by item::draft
    var query by remember { mutableStateOf("") }
    val missing = draft.recipients - hub.contacts.map { it.id }.toSet()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Новое письмо", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth(),
            label = { Text("Получатели · ${draft.recipients.size}") },
            singleLine = true,
        )
        selectedRecipients(hub, item)
        LazyColumn(Modifier.height(136.dp)) {
            items(hub.contacts.filter { it.matchesContact(query) }, key = { it.id }) { person ->
                val selected = person.id in draft.recipients
                recipientRow(person, selected, !hub.busy) {
                    val ids = if (it) draft.recipients + person.id else draft.recipients - person.id
                    draft = draft.copy(recipients = ids)
                }
            }
        }
        if (missing.isNotEmpty()) {
            Text("Некоторые получатели больше недоступны.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = {
                draft = draft.copy(recipients = draft.recipients - missing)
            }, enabled = !hub.busy) { Text("Убрать недоступных · ${missing.size}") }
        }
        OutlinedTextField(
            draft.subject,
            { draft = draft.copy(subject = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Тема письма") },
            enabled = !hub.busy,
            singleLine = true,
        )
        OutlinedTextField(
            draft.body,
            { draft = draft.copy(body = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Текст письма") },
            enabled = !hub.busy,
            isError = draft.lengthError != null,
            minLines = 4,
            maxLines = 8,
        )
        draft.lengthError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        draft.files.forEach { file ->
            TextButton(onClick = {
                draft = draft.copy(files = draft.files - file)
            }, enabled = !hub.busy) { Text("${file.name} · ${fileSize(file.size)}  ×") }
        }
        letterActions(hub, item, missing.isEmpty() && draft.lengthError == null)
    }
}

@Composable
private fun selectedRecipients(hub: MailState, item: LetterEditor) {
    val selected = hub.contacts.filter { it.id in item.draft.recipients }
    if (selected.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(selected, key = { it.id }) { recipient ->
            FilterChip(
                selected = true,
                enabled = !hub.busy,
                onClick = { item.draft = item.draft.copy(recipients = item.draft.recipients - recipient.id) },
                label = { Text("${recipient.fullName}  ×") },
            )
        }
    }
}

@Composable
private fun letterActions(hub: MailState, item: LetterEditor, available: Boolean) {
    val box = hub.mailbox
    val draft = item.draft
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { hub.sendLetter(item) }, enabled = !hub.busy && available) { Text("Отправить") }
        TextButton(onClick = {
            selectAttachments(hub::run, FILE_LIMIT - draft.files.size) {
                item.draft = draft.copy(files = draft.files + it)
            }
        }, enabled = !hub.busy && draft.files.size < FILE_LIMIT) { Text("+ Файлы ${draft.files.size}/$FILE_LIMIT") }
        TextButton(onClick = { box.select(MailFolder.DRAFTS) }, enabled = !hub.busy) {
            Text(if (item.empty) "Отмена" else "К черновикам")
        }
        if (!item.empty) discardDraftButton(!hub.busy) { box.discard(item) }
    }
}

@Composable
internal fun discardDraftButton(enabled: Boolean, discard: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(onClick = { confirm = true }, enabled = enabled) {
        Text("Удалить", color = MaterialTheme.colorScheme.error)
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Удалить черновик?") },
            text = { Text("Восстановить содержимое черновика не получится.") },
            confirmButton = {
                TextButton(onClick = discard) { Text("Удалить черновик") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun recipientRow(person: Contact, selected: Boolean, enabled: Boolean, select: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(44.dp).toggleable(selected, enabled = enabled, onValueChange = select),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(selected, null, enabled = enabled)
        Text("${person.fullName} · ${person.email}", style = MaterialTheme.typography.bodyMedium)
    }
}

private fun Contact.matchesContact(text: String) =
    fullName.contains(text.trim(), true) || email.contains(text.trim(), true)
