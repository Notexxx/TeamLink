package ru.teamlink.executor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ensureActive
import ru.teamlink.client.ApiClient
import ru.teamlink.client.ClientSession
import ru.teamlink.client.ProjectFailure
import ru.teamlink.client.ProjectNavigator
import ru.teamlink.client.Screen
import ru.teamlink.shared.dto.ProjectDto
import java.io.IOException

internal class MyProjectsScreen(
    api: ApiClient,
    private val session: ClientSession,
    private val logout: () -> Unit,
) : Screen(api), ProjectNavigator {
    private var screen by mutableStateOf<TopicScreen?>(null)

    override fun openProject(project: ProjectDto) {
        screen = TopicScreen(api, session, project, logout) { screen = null }
    }

    @Composable
    override fun Content() {
        val current = screen
        if (current != null) {
            current.Content()
        } else {
            myProjects(session.user.fullName, logout, open = ::openProject) { api.myProjects(session) }
        }
    }
}

@Composable
internal fun myProjects(
    name: String,
    logout: () -> Unit,
    open: (ProjectDto) -> Unit = {},
    load: suspend () -> List<ProjectDto>,
) {
    var revision by remember { mutableIntStateOf(0) }
    var projects by remember(revision) { mutableStateOf<List<ProjectDto>?>(null) }
    var error by remember(revision) { mutableStateOf<String?>(null) }
    val filters = remember { ProjectFilters() }
    LaunchedEffect(revision) {
        try {
            val result = load().distinctBy { it.id }
            ensureActive()
            if (result.none { it.id == filters.selectedId }) filters.selectedId = null
            projects = result
        } catch (failure: ProjectFailure) {
            ensureActive()
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            ensureActive()
            error = "Не удалось загрузить проекты. Проверьте подключение."
        }
    }

    val rows = projects
    val issue = error
    val refresh = { revision += 1 }
    Surface(Modifier.fillMaxSize(), color = Color.White) {
        Column {
            toolbar(name, rows != null || issue != null, refresh, logout)
            when {
                issue != null -> Column(Modifier.padding(24.dp)) {
                    Text(issue, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = refresh) { Text("Повторить") }
                }

                rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())

                rows.isEmpty() -> Text("Вы пока не участвуете в проектах.", Modifier.padding(24.dp))

                else -> projectBrowser(rows, filters, open)
            }
        }
    }
}

private class ProjectFilters {
    var archived by mutableStateOf(false)
    var query by mutableStateOf("")
    var selectedId by mutableStateOf<Long?>(null)
}

@Composable
private fun projectBrowser(rows: List<ProjectDto>, filters: ProjectFilters, open: (ProjectDto) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 700.dp
        val visible = rows.filter {
            it.isArchived == filters.archived && it.name.contains(filters.query.trim(), true)
        }
        val selected = visible.find { it.id == filters.selectedId } ?: visible.firstOrNull()
        Row(Modifier.fillMaxSize()) {
            val width = if (compact) Modifier.fillMaxWidth() else Modifier.width(330.dp)
            Column(width.fillMaxHeight().background(sidebar).padding(18.dp)) {
                Text("Мои проекты", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                projectFilters(rows, filters)
                if (selected != null) {
                    OutlinedButton(onClick = { open(selected) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Темы проекта →")
                    }
                }
                if (visible.isEmpty()) {
                    Text(emptyMessage(filters.query, filters.archived))
                } else {
                    key(filters.archived, filters.query) {
                        projectList(visible, selected, compact) { filters.selectedId = it }
                    }
                }
            }
            if (!compact && selected != null) {
                key(selected.id) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(28.dp)) {
                        projectDetails(selected)
                    }
                }
            }
        }
    }
}

@Composable
private fun toolbar(name: String, enabled: Boolean, refresh: () -> Unit, logout: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("TeamLink Workspace", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(
            name,
            Modifier.weight(1f),
            color = Color.White,
            maxLines = 1,
            textAlign = TextAlign.End,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = refresh, enabled = enabled) { Text("Обновить", color = Color.White) }
        TextButton(onClick = logout) { Text("Выйти", color = Color.White) }
    }
}

@Composable
private fun projectFilters(rows: List<ProjectDto>, filters: ProjectFilters) {
    OutlinedTextField(
        filters.query,
        { filters.query = it },
        Modifier.fillMaxWidth().padding(top = 12.dp),
        label = { Text("Название проекта") },
        singleLine = true,
        trailingIcon = {
            if (filters.query.isNotEmpty()) TextButton(onClick = { filters.query = "" }) { Text("Очистить") }
        },
    )
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false, true).forEach { archive ->
            val title = if (archive) "Архив" else "Активные"
            FilterChip(
                selected = filters.archived == archive,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = selectedColor),
                onClick = { filters.archived = archive },
                label = { Text("$title · ${rows.count { it.isArchived == archive }}") },
            )
        }
    }
}

@Composable
private fun projectList(rows: List<ProjectDto>, selected: ProjectDto?, compact: Boolean, select: (Long) -> Unit) {
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.padding(end = 10.dp), state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, key = { it.id }) { row ->
                val active = row.id == selected?.id
                Surface(
                    modifier = Modifier.fillMaxWidth().selectable(active) { select(row.id) },
                    color = if (active) selectedColor else Color.White,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (compact && active) {
                            projectDetails(row)
                        } else {
                            Text(
                                row.name,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text("Открытых тем · ${row.openTopicCount}", style = MaterialTheme.typography.bodySmall)
                        }
                        row.unreadCommentCount?.let {
                            Text(
                                "Новых комментариев · $it",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun projectDetails(project: ProjectDto) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            if (project.isArchived) "АРХИВ · ТОЛЬКО ЧТЕНИЕ" else "АКТИВНЫЙ ПРОЕКТ",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
        )
        Text(project.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(project.description.ifBlank { "Описание пока не добавлено" })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            metric("Участники", project.memberCount, Modifier.weight(1f))
            metric("Открытые темы", project.openTopicCount, Modifier.weight(1f))
        }
    }
}

@Composable
private fun metric(label: String, count: Int, modifier: Modifier) {
    Column(modifier.background(sidebar, MaterialTheme.shapes.medium).padding(14.dp)) {
        Text(
            count.toString(),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun emptyMessage(query: String, archived: Boolean) = when {
    query.isNotBlank() -> "По этому названию ничего не найдено."
    archived -> "В архиве пока нет проектов."
    else -> "Нет активных проектов."
}

private val sidebar = Color(0xFFF2F7F5)
private val selectedColor = Color(0xFFD8EFE4)
