package ru.teamlink.executor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import ru.teamlink.client.ApiClient
import ru.teamlink.client.ClientSession
import ru.teamlink.client.CommentPanel
import ru.teamlink.client.ProjectFailure
import ru.teamlink.client.Screen
import ru.teamlink.client.categoryColor
import ru.teamlink.client.filterChoice
import ru.teamlink.client.timeLabel
import ru.teamlink.client.topicForm
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.TopicStatus
import java.io.IOException

internal class TopicScreen(
    api: ApiClient,
    private val session: ClientSession,
    private val project: ProjectDto,
    private val logout: () -> Unit,
    private val back: () -> Unit,
) : Screen(api) {
    private var discussion by mutableStateOf<CommentPanel?>(null)
    private var materials by mutableStateOf<MaterialsScreen?>(null)
    private val topics = api.topics(session)
    private var rows by mutableStateOf(emptyList<Topic>())
    private var categories by mutableStateOf(emptyList<TopicCategory>())
    private var category by mutableStateOf<Long?>(null)
    private var status by mutableStateOf<TopicStatus?>(null)
    private var editing by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        discussion?.let {
            it.content()
            return
        }
        materials?.let {
            it.Content()
            return
        }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { refresh() }
        val visible = rows.filter {
            (category == null || it.categoryId == category) && (status == null || it.status == status)
        }
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = back, enabled = !busy) { Text("← Мои проекты") }
                Text(project.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { scope.launch { refresh() } }, enabled = !busy) { Text("Обновить") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            filters()
            if (!editing) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!busy && visible.isEmpty() && error == null) item { Text("Нет тем по выбранным условиям") }
                items(visible.sortedByDescending { it.lastActivityAt }, key = { it.id }) { row -> card(row) }
            }
        }
        if (editing) {
            topicForm(null, categories, busy, error, cancel = {
                editing = false
                error = null
            }) { draft -> scope.launch { create(draft) } }
        }
    }

    @Composable
    private fun filters() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (project.isArchived) {
                Text("Архив · Только чтение")
            } else {
                Button(onClick = { editing = true }, enabled = !busy && categories.isNotEmpty()) {
                    Text("+ Новая тема")
                }
            }
            TextButton(onClick = ::showFiles, enabled = !busy && error == null) { Text("Материалы") }
            val labels = listOf(null to "Все", TopicStatus.OPEN to "Открытые", TopicStatus.CLOSED to "Закрытые")
            labels.forEach { (value, label) ->
                FilterChip(status == value, { status = value }, { Text(label) })
            }
            filterChoice("Категория", categories.map { it.id to it.name }, category, !busy) { category = it }
        }
    }

    @Composable
    private fun card(row: Topic) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val label = categories.find { it.id == row.categoryId }
                val state = if (row.status == TopicStatus.OPEN) "Открыта" else "Закрыта"
                Text("${label?.name ?: "Без категории"}  ·  $state", color = categoryColor(label?.color))
                Text(row.title, style = MaterialTheme.typography.titleLarge)
                if (row.body.isNotBlank()) Text(row.body)
                TextButton(onClick = { discuss(row) }, enabled = !busy) { Text("Комментарии и вложения") }
                Text(
                    "${row.author.fullName} · ${timeLabel(row.lastActivityAt)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    private fun showFiles() {
        materials = MaterialsScreen(api, topics.comments, rows, logout, { file ->
            discuss(file.topic, file.comment.id)
        }) { materials = null }
    }

    private fun discuss(row: Topic, focusId: Long? = null) {
        val label = categories.find { it.id == row.categoryId }?.name ?: "Без категории"
        discussion = CommentPanel(topics.comments, session.user.id, row, project.isArchived, logout, label, focusId) {
            discussion = null
        }
    }

    private suspend fun refresh() = request {
        rows = emptyList()
        categories = emptyList()
        val labels = topics.categories(project.id)
        rows = topics.list(project.id)
        categories = labels
        if (labels.none { it.id == category }) category = null
    }

    private suspend fun create(draft: TopicDraft) = request {
        val created = topics.create(project.id, draft)
        rows = listOf(created) + rows
        category = null
        status = null
        editing = false
    }

    private suspend fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            action()
        } catch (failure: ProjectFailure) {
            currentCoroutineContext().ensureActive()
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            error = "Не удалось связаться с сервером. Повторите попытку."
        } finally {
            busy = false
        }
    }
}
