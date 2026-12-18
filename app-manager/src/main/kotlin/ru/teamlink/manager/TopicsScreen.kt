package ru.teamlink.manager

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.TopicStatus
import java.io.IOException

internal data class TopicFilter(
    val category: Long? = null,
    val status: TopicStatus? = null,
    val author: Long? = null,
) {
    fun apply(topics: List<Topic>): List<Topic> = topics.asSequence()
        .filter { category == null || it.categoryId == category }
        .filter { status == null || it.status == status }
        .filter { author == null || it.author.id == author }
        .sortedByDescending { it.lastActivityAt }
        .toList()
}

internal class TopicsScreen(
    api: ApiClient,
    private val session: ClientSession,
    private val project: ProjectDto,
    private val logout: () -> Unit,
    private val back: () -> Unit,
) : Screen(api) {
    private var discussion by mutableStateOf<CommentPanel?>(null)
    private val topics = api.topics(session)
    private var rows by mutableStateOf(emptyList<Topic>())
    private var categories by mutableStateOf(emptyList<TopicCategory>())
    private var filter by mutableStateOf(TopicFilter())
    private var editing by mutableStateOf(false)
    private var summary by mutableStateOf(false)
    private var original by mutableStateOf<Topic?>(null)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        discussion?.let {
            it.content()
            return
        }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { refresh() }
        val visible = filter.apply(rows)
        Column(Modifier.fillMaxSize().background(topicsBackground)) {
            Row(
                Modifier.fillMaxWidth().background(Color.White).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = back, enabled = !busy) { Text("← Проекты") }
                Text(
                    project.name,
                    Modifier.weight(1f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { scope.launch { refresh() } }, enabled = !busy) { Text("Обновить") }
                if (!project.isArchived) {
                    Button(onClick = { edit(null) }, enabled = !busy && categories.isNotEmpty()) {
                        Text("+ Новая тема")
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Темы проекта  ·  ${visible.size}", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { summary = true }, enabled = !busy) { Text("Категории и сводка") }
                    }
                    if (project.isArchived) Text("Проект в архиве. Доступен только просмотр.")
                    filters()
                    if (!editing) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (visible.isEmpty() && !busy && error == null) {
                        Text(if (rows.isEmpty()) "В проекте пока нет тем" else "По этим фильтрам тем нет")
                    }
                }
                items(visible, key = { it.id }) { row -> topicRow(row) }
            }
        }
        if (summary) summaryDialog()
        if (editing) {
            topicForm(original, categories, busy, error, cancel = {
                editing = false
                error = null
            }) { draft -> scope.launch { save(draft) } }
        }
    }

    @Composable
    private fun summaryDialog() {
        val scope = rememberCoroutineScope()
        categoryDialog(categories, rows, !busy && !project.isArchived, error, close = {
            if (!busy) {
                summary = false
                error = null
            }
        }) { id, change -> scope.launch { saveCategory(id, change) } }
    }

    private suspend fun saveCategory(id: Long?, change: CategoryChange) = request {
        val saved = topics.category(project.id, id, change)
        categories = categories.filterNot { it.id == saved.id } + saved
        summary = false
    }

    @Composable
    private fun filters() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val labels = listOf(null to "Все", TopicStatus.OPEN to "Открытые", TopicStatus.CLOSED to "Закрытые")
            labels.forEach { (status, label) ->
                FilterChip(filter.status == status, { filter = filter.copy(status = status) }, { Text(label) })
            }
            filterChoice("Категория", categories.map { it.id to it.name }, filter.category, !busy) {
                filter = filter.copy(category = it)
            }
            val authors = rows.map { it.author.id to it.author.fullName }.distinctBy { it.first }
            filterChoice("Автор", authors, filter.author, !busy) { filter = filter.copy(author = it) }
            if (filter != TopicFilter()) TextButton(onClick = { filter = TopicFilter() }) { Text("Сбросить") }
        }
    }

    @Composable
    private fun topicRow(row: Topic) {
        val scope = rememberCoroutineScope()
        val open = row.status == TopicStatus.OPEN
        val status = if (open) "Открыта" else "Закрыта"
        val label = categories.find { it.id == row.categoryId }
        val category = label?.name ?: "Без категории"
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("$status   ·   $category", color = categoryColor(label?.color), fontWeight = FontWeight.Bold)
                Text(row.title, style = MaterialTheme.typography.titleMedium)
                if (row.body.isNotBlank()) Text(row.body)
                TextButton(onClick = { discuss(row) }, enabled = !busy) { Text("Комментарии и вложения") }
                Text(
                    "${row.author.fullName}   ·   ${timeLabel(row.lastActivityAt)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!project.isArchived) {
                    Row {
                        TextButton(onClick = { edit(row) }, enabled = !busy && categories.isNotEmpty()) {
                            Text("Изменить")
                        }
                        TextButton(onClick = { scope.launch { toggle(row) } }, enabled = !busy) {
                            Text(if (open) "Закрыть тему" else "Открыть снова")
                        }
                    }
                }
            }
        }
    }

    private fun edit(row: Topic?) {
        original = row
        editing = true
        error = null
    }

    private fun discuss(row: Topic) {
        val label = categories.find { it.id == row.categoryId }?.name ?: "Без категории"
        discussion = CommentPanel(topics.comments, session.user.id, row, project.isArchived, logout, label) {
            discussion = null
        }
    }

    private suspend fun refresh() = request {
        rows = emptyList()
        categories = emptyList()
        val labels = topics.categories(project.id)
        rows = topics.list(project.id)
        categories = labels
        filter = TopicFilter()
    }

    private suspend fun save(draft: TopicDraft) = request {
        val row = original
        val saved = if (row == null) {
            topics.create(project.id, draft)
        } else {
            topics.update(row.id, TopicChange(draft.title, draft.body, draft.categoryId))
        }
        rows = listOf(saved) + rows.filterNot { it.id == saved.id }
        filter = TopicFilter()
        editing = false
    }

    private suspend fun toggle(row: Topic) = request {
        val status = if (row.status == TopicStatus.OPEN) TopicStatus.CLOSED else TopicStatus.OPEN
        val updated = topics.update(row.id, TopicChange(status = status))
        rows = rows.map { if (it.id == row.id) updated else it }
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

private val topicsBackground = Color(0xFFF3F6FB)
