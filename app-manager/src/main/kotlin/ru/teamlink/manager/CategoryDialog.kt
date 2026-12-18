package ru.teamlink.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.teamlink.client.categoryColor
import ru.teamlink.client.timeLabel
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.model.TopicStatus

private val palette = mapOf("Синий" to "#2456A6", "Зелёный" to "#166B60", "Красный" to "#C0392B")

@Composable
internal fun categoryDialog(
    items: List<TopicCategory>,
    rows: List<Topic>,
    writable: Boolean,
    error: String?,
    close: () -> Unit,
    save: (Long?, CategoryChange) -> Unit,
) {
    var selected by remember { mutableStateOf<TopicCategory?>(null) }
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(palette.values.first()) }
    val request = CategoryChange(name.trim(), color)
    val validation = request.error(items, selected?.id)
    val groups = remember(rows) { rows.groupBy { it.categoryId } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Категории и сводка") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items.forEach { label ->
                    categorySummary(label, groups[label.id].orEmpty())
                    if (label.projectId != null && writable) {
                        TextButton(onClick = {
                            selected = label
                            name = label.name
                            color = label.color
                        }) { Text("Изменить категорию") }
                    }
                }
                if (writable) {
                    OutlinedTextField(
                        name,
                        { name = it },
                        Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(if (selected == null) "Новая категория" else "Название") },
                    )
                    Row {
                        palette.forEach { (title, hex) ->
                            FilterChip(color == hex, { color = hex }, { Text(title, color = categoryColor(hex)) })
                        }
                    }
                    if (validation != null && name.isNotEmpty()) {
                        Text(validation, color = MaterialTheme.colorScheme.error)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (writable) {
                Button(onClick = { save(selected?.id, request) }, enabled = validation == null) {
                    Text(if (selected == null) "Создать" else "Сохранить")
                }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Закрыть") } },
    )
}

@Composable
private fun categorySummary(label: TopicCategory, rows: List<Topic>) {
    val open = rows.count { it.status == TopicStatus.OPEN }
    Text(label.name, color = categoryColor(label.color), style = MaterialTheme.typography.titleMedium)
    Text("Открытых · $open    Закрытых · ${rows.size - open}")
    rows.maxByOrNull { it.lastActivityAt }?.let { latest ->
        Text(
            "Последнее изменение · ${timeLabel(latest.lastActivityAt)} · ${latest.title}",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
