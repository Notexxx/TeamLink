package ru.teamlink.executor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.client.ApiClient
import ru.teamlink.client.CommentApi
import ru.teamlink.client.ProjectFailure
import ru.teamlink.client.Screen
import ru.teamlink.client.attachmentButton
import ru.teamlink.client.choice
import ru.teamlink.client.timeLabel
import ru.teamlink.shared.dto.Topic
import java.io.IOException

internal class MaterialsScreen(
    api: ApiClient,
    val comments: CommentApi,
    val topics: List<Topic>,
    val logout: () -> Unit,
    val open: (ProjectFile) -> Unit,
    private val back: () -> Unit,
) : Screen(api) {
    val materials = MaterialBrowser()
    var busy by mutableStateOf(false)
        private set
    private var error by mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = back, enabled = !busy) { Text("← К темам") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            projectMaterials(this@MaterialsScreen)
        }
    }

    suspend fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            action()
        } catch (failure: ProjectFailure) {
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            error = "Не удалось получить вложение."
        } finally {
            busy = false
        }
    }
}

@Composable
private fun projectMaterials(state: MaterialsScreen) {
    var files by remember { mutableStateOf<List<ProjectFile>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    val topics = state.topics
    val browser = state.materials
    LaunchedEffect(attempt, topics) {
        failure = null
        try {
            val result = state.comments.projectFiles(topics)
            ensureActive()
            if (result.none { it.extension == browser.extension } && browser.extension != null) {
                browser.update(type = null)
            }
            files = result
        } catch (problem: ProjectFailure) {
            ensureActive()
            if (problem.expired) state.logout() else failure = problem.reason
        } catch (_: IOException) {
            failure = "Не удалось получить материалы проекта."
        }
    }
    val loaded = files
    val issue = failure
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Материалы проекта", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        if (!loaded.isNullOrEmpty() && issue == null) {
            choice(browser.order.label, FileOrder.entries.map { it to it.label }, true) { browser.update(sort = it) }
        }
    }
    when {
        issue != null -> {
            Text(issue, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { attempt++ }) { Text("Повторить") }
        }

        loaded == null -> LinearProgressIndicator(Modifier.fillMaxWidth())

        loaded.isEmpty() -> Text("К комментариям пока не прикрепляли файлы.")

        else -> materialList(state, browser, loaded)
    }
}

@Composable
private fun materialList(state: MaterialsScreen, browser: MaterialBrowser, files: List<ProjectFile>) {
    OutlinedTextField(
        browser.query,
        { browser.update(text = it) },
        Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("Имя файла, тема или автор") },
    )
    val types = remember(files) { files.map { it.extension }.filter { it.isNotEmpty() }.distinct().sorted() }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf(null) + types).forEach { type ->
            FilterChip(
                selected = browser.extension == type,
                onClick = { browser.update(type = type) },
                label = { Text(type ?: "Все файлы") },
            )
        }
    }
    val rows = remember(files, browser.query, browser.extension, browser.order) { browser.visible(files) }
    if (rows.isEmpty()) {
        Text("По этим условиям файлов нет")
        TextButton(onClick = { browser.update(text = "", type = null) }) { Text("Сбросить условия") }
        return
    }
    Text("Файлов · ${rows.size} из ${files.size}", style = MaterialTheme.typography.labelLarge)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = browser.list) {
            items(rows, key = { it.comment.id to it.file.id }) { row ->
                materialRow(row, state)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(browser.list), Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun materialRow(row: ProjectFile, state: MaterialsScreen) {
    val note = row.comment
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(row.file.name, fontWeight = FontWeight.SemiBold)
        Text("${note.author.fullName} · ${timeLabel(note.createdAt)}", style = MaterialTheme.typography.bodySmall)
        val scope = rememberCoroutineScope()
        attachmentButton(row.file, state.busy, state.comments.attachments, {
            scope.launch { state.request(it) }
        }, compact = true)
        TextButton(onClick = { state.open(row) }, enabled = !state.busy) {
            Text("К комментарию в теме «${row.topic.title}» →")
        }
    }
    HorizontalDivider()
}
