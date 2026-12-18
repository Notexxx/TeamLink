package ru.teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicDraft
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

@Composable
fun topicForm(
    topic: Topic?,
    categories: List<TopicCategory>,
    busy: Boolean,
    error: String?,
    cancel: () -> Unit,
    save: (TopicDraft) -> Unit,
) {
    var title by remember { mutableStateOf(topic?.title.orEmpty()) }
    var body by remember { mutableStateOf(topic?.body.orEmpty()) }
    var category by remember { mutableStateOf(topic?.categoryId ?: categories.first().id) }
    val draft = TopicDraft(title.trim(), body.trim(), category)
    val validation = draft.titleError()
    val current = categories.find { it.id == category }
    AlertDialog(
        onDismissRequest = { if (!busy) cancel() },
        title = { Text(if (topic == null) "Новая тема" else "Изменить тему") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    title,
                    { title = it },
                    Modifier.fillMaxWidth(),
                    enabled = !busy,
                    singleLine = true,
                    label = { Text("Заголовок") },
                    isError = validation != null && title.isNotEmpty(),
                )
                if (validation != null && title.isNotEmpty()) Text(validation, color = MaterialTheme.colorScheme.error)
                choice(current?.name ?: "Категория", categories.map { it.id to it.name }, !busy) { category = it }
                OutlinedTextField(
                    body,
                    { body = it },
                    Modifier.fillMaxWidth(),
                    enabled = !busy,
                    minLines = 3,
                    maxLines = 7,
                    label = { Text("Описание") },
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = { save(draft) }, enabled = !busy && validation == null && current != null) {
                Text("Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = cancel, enabled = !busy) { Text("Отмена") } },
    )
}

@Composable
fun filterChoice(
    label: String,
    items: List<Pair<Long, String>>,
    selected: Long?,
    enabled: Boolean,
    choose: (Long?) -> Unit,
) {
    val value = items.find { it.first == selected }?.second ?: label
    choice(value, listOf(null to "Все") + items, enabled, select = choose)
}

@Composable
fun <T> choice(
    label: String,
    items: List<Pair<T, String>>,
    enabled: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
    select: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled && items.isNotEmpty()) {
            Text(label, Modifier.weight(1f, fill = false), color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("  ▾", color = color)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = {
                    expanded = false
                    select(id)
                })
            }
        }
    }
}

fun timeLabel(time: Instant): String = dateTime.format(time.toJavaInstant())

fun categoryColor(value: String?): Color {
    val rgb = value?.removePrefix("#")?.takeIf { it.length == RGB_LENGTH }?.toIntOrNull(RADIX)
    return if (rgb == null) fallback else Color(rgb or OPAQUE)
}

private const val RGB_LENGTH = 6
private const val RADIX = 16
private const val OPAQUE = -0x1000000
private val fallback = Color(0xFF2456A6)

private val dateTime = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())
