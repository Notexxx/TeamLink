package ru.teamlink.client

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.model.TopicStatus
import java.io.IOException

class CommentPanel(
    private val api: CommentApi,
    private val me: Long,
    private val topic: Topic,
    private val archived: Boolean,
    private val logout: () -> Unit,
    private val category: String,
    private val focusId: Long? = null,
    private val back: () -> Unit,
) {
    private var rows by mutableStateOf<List<Comment>?>(null)
    private var text by mutableStateOf("")
    private var files by mutableStateOf(emptyList<PendingFile>())
    private var edited by mutableStateOf<Comment?>(null)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var scrollTo = focusId

    @Composable
    fun content(backLabel: String = if (focusId == null) "← К темам" else "← К материалам") {
        val scope = rememberCoroutineScope()
        val list = rememberLazyListState()
        LaunchedEffect(Unit) { refresh() }
        val visible = list.layoutInfo.visibleItemsInfo.lastOrNull()?.key as? Long
        val minimized = localMinimizedWindow.current != null
        LaunchedEffect(visible, minimized) {
            if (!minimized && visible != null) readThrough(visible)
        }
        LaunchedEffect(rows?.size) {
            val comments = rows ?: return@LaunchedEffect
            val focus = comments.indexOfFirst { it.id == scrollTo }
            list.scrollToItem(if (focus >= 0) focus + 1 else comments.size)
            scrollTo = null
        }
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                TextButton(onClick = back, enabled = !busy) {
                    Text(backLabel)
                }
                TextButton(onClick = { scope.launch { refresh() } }, enabled = !busy) { Text("Обновить") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            header()
            val writable = !archived && topic.status == TopicStatus.OPEN
            LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item {
                    if (topic.body.isNotBlank()) Text(topic.body)
                    if (rows?.isEmpty() == true) Text("Здесь ещё нет комментариев")
                }
                items(rows.orEmpty(), key = { it.id }) { row -> comment(row, writable) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (!writable) {
                Text(if (archived) "Проект в архиве. Доступен только просмотр." else "Тема закрыта.")
            } else if (rows != null) {
                composer()
            }
        }
    }

    @Composable
    private fun header() {
        val status = if (topic.status == TopicStatus.OPEN) "Открыта" else "Закрыта"
        Text(topic.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("$category · $status · ${topic.author.fullName}", style = MaterialTheme.typography.bodyMedium)
    }

    @Composable
    private fun comment(row: Comment, writable: Boolean) {
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxWidth()) {
            val label = if (row.editedAt == null) "" else " · изменено"
            Text(
                "${row.author.fullName} · ${timeLabel(row.createdAt)}$label",
                color = MaterialTheme.colorScheme.primary,
            )
            if (row.id == focusId) Text("Исходный комментарий", color = MaterialTheme.colorScheme.primary)
            Text(row.body)
            row.files.forEach { file ->
                attachmentButton(file, busy, api.attachments, { scope.launch { request(it) } })
            }
            if (writable && row.author.id == me) {
                TextButton(
                    enabled = !busy && edited == null && text.isEmpty() && files.isEmpty(),
                    onClick = {
                        edited = row
                        text = row.body
                    },
                ) { Text("Изменить комментарий") }
            }
        }
    }

    @Composable
    private fun composer() {
        val scope = rememberCoroutineScope()
        val original = edited
        OutlinedTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth(),
            enabled = !busy,
            maxLines = 4,
            label = { Text(if (original == null) "Комментарий" else "Изменение комментария") },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { scope.launch { save(original) } }, enabled = text.isNotBlank() && !busy) {
                Text(if (original == null) "Отправить" else "Сохранить")
            }
            if (original == null) {
                attachmentPicker(files, busy, { scope.launch { request(it) } }) { files = it }
            } else {
                TextButton(onClick = ::clear, enabled = !busy) { Text("Отмена") }
            }
        }
    }

    private suspend fun readThrough(id: Long) {
        try {
            api.markRead(topic.id, id)
        } catch (failure: ProjectFailure) {
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            error = "Не удалось обновить отметку о прочтении."
        }
    }

    private fun clear() {
        edited = null
        text = ""
        files = emptyList()
    }

    private suspend fun refresh() = request {
        rows = null
        rows = api.list(topic.id).sortedBy { it.createdAt }
    }

    private suspend fun save(original: Comment?) = request {
        val row = if (original == null) api.add(topic.id, text, files) else api.edit(original.id, text)
        rows = (rows.orEmpty().filterNot { it.id == row.id } + row).sortedBy { it.createdAt }
        clear()
    }

    private suspend fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            action()
        } catch (issue: ProjectFailure) {
            currentCoroutineContext().ensureActive()
            if (issue.expired) logout() else error = issue.reason
        } catch (_: IOException) {
            error = "Не удалось выполнить запрос. Повторите попытку."
        } finally {
            busy = false
        }
    }
}

@Composable
internal fun attachmentPicker(
    files: List<PendingFile>,
    busy: Boolean,
    request: (suspend () -> Unit) -> Unit,
    update: (List<PendingFile>) -> Unit,
) {
    TextButton(onClick = {
        selectAttachments(request, FILE_LIMIT - files.size) { update(files + it) }
    }, enabled = !busy && files.size < FILE_LIMIT) { Text("Прикрепить · ${files.size}/$FILE_LIMIT") }
    files.forEach { item ->
        TextButton(onClick = { update(files - item) }, enabled = !busy) { Text("${item.name} ×") }
    }
}
