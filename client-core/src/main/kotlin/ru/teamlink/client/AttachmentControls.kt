package ru.teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.Attachment
import java.io.File
import java.nio.charset.CharacterCodingException
import javax.swing.JFileChooser

internal fun selectAttachments(
    request: (suspend () -> Unit) -> Unit,
    remaining: Int,
    attach: (List<PendingFile>) -> Unit,
) {
    val dialog = JFileChooser().apply {
        dialogTitle = "Прикрепить файлы до 20 МБ"
        isMultiSelectionEnabled = true
    }
    if (dialog.showDialog(null, "Прикрепить") == JFileChooser.APPROVE_OPTION) {
        request { attach(readFiles(dialog.selectedFiles.toList(), remaining)) }
    }
}

@Composable
internal fun attachmentButton(
    file: Attachment,
    busy: Boolean,
    api: FileApi,
    request: (suspend () -> Unit) -> Unit,
    compact: Boolean = false,
) {
    var preview by remember(file) { mutableStateOf<String?>(null) }
    val text = preview
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { request { saveAttachment(api, file) } },
                modifier = Modifier.weight(1f, fill = false),
                enabled = !busy,
            ) {
                val label = if (compact) "Скачать" else "Скачать · ${file.name}"
                Text("$label (${fileSize(file.size)})")
            }
            if (file.canPreview()) {
                TextButton(onClick = {
                    if (text == null) request { preview = api.preview(file) } else preview = null
                }, enabled = !busy) { Text(if (text == null) "Просмотр" else "Скрыть") }
            }
        }
        if (text != null) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                SelectionContainer {
                    Text(
                        text,
                        Modifier.fillMaxWidth().heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState()).padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

internal fun fileSize(bytes: Long): String = when {
    bytes < KIB -> "$bytes Б"
    bytes < MIB -> "%.1f КБ".format(bytes.toDouble() / KIB)
    else -> "%.1f МБ".format(bytes.toDouble() / MIB)
}

private const val KIB = 1024L
private const val MIB = KIB * KIB

private suspend fun saveAttachment(api: FileApi, file: Attachment) {
    checkFile(file.name, file.size)
    val dialog = JFileChooser().apply {
        dialogTitle = "Сохранить вложение"
        selectedFile = File(file.name)
    }
    if (dialog.showDialog(null, "Сохранить") == JFileChooser.APPROVE_OPTION) {
        val destination = dialog.selectedFile
        if (checkFile(destination.name, file.size) != checkFile(file.name, file.size)) {
            throw ProjectFailure("Сохраните исходное расширение файла.")
        }
        writeDownload(destination, api.checkedDownload(file))
    }
}

private suspend fun FileApi.checkedDownload(file: Attachment): ByteArray {
    checkFile(file.name, file.size)
    val data = download(file.id)
    if (data.size.toLong() != file.size) throw ProjectFailure("Размер вложения не совпадает. Обновите список.")
    return data
}

internal fun Attachment.canPreview() = size in 0..PREVIEW_LIMIT &&
    name.substringAfterLast('.', "").lowercase() in setOf("txt", "csv")

internal suspend fun FileApi.preview(file: Attachment): String {
    if (!file.canPreview()) throw ProjectFailure("Предпросмотр недоступен.")
    val data = checkedDownload(file)
    return try {
        data.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").ifEmpty { "Файл пуст" }
    } catch (_: CharacterCodingException) {
        throw ProjectFailure("Для просмотра нужен текст в UTF-8. Файл можно скачать.")
    }
}

private const val PREVIEW_LIMIT = 64 * KIB
