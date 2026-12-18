package ru.teamlink.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.teamlink.client.ApiClient
import ru.teamlink.client.ClientSession
import ru.teamlink.client.ProjectFailure
import ru.teamlink.client.ProjectNavigator
import ru.teamlink.client.Screen
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UpdateProjectRequest
import java.io.IOException

internal class ProjectsScreen(
    api: ApiClient,
    private val session: ClientSession,
    private val logout: () -> Unit,
) : Screen(api), ProjectNavigator {
    private val projects = api.projects(session)
    private var owned by mutableStateOf(emptyList<ProjectDto>())
    private var selectedId by mutableStateOf<Long?>(null)
    private var archived by mutableStateOf(false)
    private var editor by mutableStateOf(false)
    private var discussion by mutableStateOf<TopicsScreen?>(null)
    private var original by mutableStateOf<ProjectDto?>(null)
    private var confirming by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    override fun openProject(project: ProjectDto) {
        if (project.ownerId != session.user.id) throw ProjectFailure("Откройте этот проект в TeamLink Workspace.")
        selectedId = project.id
        archived = project.isArchived
        discussion = TopicsScreen(api, session, project, logout) { discussion = null }
    }

    @Composable
    override fun Content() {
        discussion?.let {
            it.Content()
            return
        }
        val scope = rememberCoroutineScope()
        val visible = owned.filter { it.isArchived == archived }
        val selected = visible.find { it.id == selectedId } ?: visible.firstOrNull()
        LaunchedEffect(Unit) { refresh() }
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Column {
                header(session.user.fullName, busy, logout) { scope.launch { refresh() } }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                    sidebar(visible, selected)
                    projectPanel(selected)
                }
            }
        }
        if (editor) {
            val edited = original
            projectEditor(edited, owned, busy, error, dismiss = {
                editor = false
                error = null
            }) { name, description ->
                scope.launch {
                    change {
                        if (edited == null) {
                            projects.create(CreateProjectRequest(name, description))
                        } else {
                            projects.update(edited.id, UpdateProjectRequest(name, description))
                        }
                    }
                }
            }
        }
        if (confirming && selected != null) confirmArchive(selected)
    }

    @Composable
    private fun projectPanel(selected: ProjectDto?) {
        val scope = rememberCoroutineScope()
        var showMembers by remember(selected?.id, error) { mutableStateOf(false) }
        if (showMembers && selected != null) {
            if (!busy) {
                projectMembers(selected, projects, logout) {
                    showMembers = false
                    scope.launch { refresh() }
                }
            }
            return
        }
        Column(
            Modifier.widthIn(min = 420.dp, max = 620.dp).verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (!editor) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (selected != null) {
                details(
                    selected,
                    busy,
                    members = { showMembers = true },
                    edit = { edit(selected) },
                    archive = { confirming = true },
                    restore = { scope.launch { setArchived(selected, false) } },
                )
            } else if (!busy && error == null) {
                Text(if (archived) "В архиве пока нет проектов" else "Создайте первый проект")
            }
        }
    }

    @Composable
    private fun sidebar(visible: List<ProjectDto>, selected: ProjectDto?) {
        LazyColumn(
            Modifier.width(310.dp).fillMaxHeight().background(sidebarColor).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text("Мои проекты", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listFilter(false, "Активные")
                    listFilter(true, "Архив")
                }
                Button(
                    onClick = { edit(null) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("+  Новый проект") }
            }
            items(visible, key = { it.id }) { project ->
                val active = project == selected
                Surface(
                    modifier = Modifier.fillMaxWidth().selectable(active) { selectedId = project.id },
                    color = if (active) selectedColor else Color.White,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            project.name,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Участников ${project.memberCount}   ·   Открытых тем ${project.openTopicCount}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (active) {
                            TextButton(
                                enabled = !busy,
                                onClick = { openProject(project) },
                            ) { Text("Темы проекта →") }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun listFilter(value: Boolean, label: String) {
        FilterChip(
            selected = archived == value,
            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = selectedColor),
            onClick = { archived = value },
            label = { Text("$label  ${owned.count { it.isArchived == value }}") },
        )
    }

    @Composable
    private fun confirmArchive(project: ProjectDto) {
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { if (!busy) confirming = false },
            containerColor = Color.White,
            title = { Text("Перенести проект в архив?") },
            text = { Text("«${project.name}» и его темы будут доступны только для чтения.") },
            confirmButton = {
                Button(onClick = { scope.launch { setArchived(project, true) } }, enabled = !busy) {
                    Text("В архив")
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }, enabled = !busy) { Text("Отмена") } },
        )
    }

    private fun edit(project: ProjectDto?) {
        original = project
        editor = true
        error = null
    }

    private suspend fun setArchived(project: ProjectDto, value: Boolean) {
        change { projects.update(project.id, UpdateProjectRequest(isArchived = value)) }
        confirming = false
    }

    private suspend fun refresh() = request {
        owned = projects.list().filter { it.ownerId == session.user.id }
    }

    private suspend fun change(save: suspend () -> ProjectDto) = request {
        val updated = save()
        if (updated.ownerId != session.user.id) {
            throw ProjectFailure("Изменился владелец проекта. Обновите список.")
        }
        owned = listOf(updated) + owned.filterNot { it.id == updated.id }
        selectedId = updated.id
        archived = updated.isArchived
        editor = false
    }

    private suspend fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            action()
        } catch (failure: ProjectFailure) {
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            error = "Не удалось связаться с сервером. Проверьте подключение и повторите попытку."
        } finally {
            busy = false
        }
    }
}

@Composable
private fun header(name: String, busy: Boolean, logout: () -> Unit, refresh: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(headerColor).padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("TeamLink Manager", color = Color.White, style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = refresh, enabled = !busy) {
            Text("Обновить", color = Color.White)
        }
        Text(
            name,
            Modifier.weight(1f),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
        TextButton(onClick = logout) { Text("Выйти", color = Color.White) }
    }
}

@Composable
private fun details(
    project: ProjectDto,
    busy: Boolean,
    members: () -> Unit,
    edit: () -> Unit,
    archive: () -> Unit,
    restore: () -> Unit,
) {
    Text(
        if (project.isArchived) "АРХИВ  /  ТОЛЬКО ЧТЕНИЕ" else "АКТИВНЫЙ ПРОЕКТ",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    Text(project.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Text(project.description.ifBlank { "Описание пока не добавлено" })
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        metric("Участники", project.memberCount)
        metric("Открытые темы", project.openTopicCount)
        OutlinedButton(onClick = members, enabled = !busy) { Text("Состав проекта") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (project.isArchived) {
            Button(onClick = restore, enabled = !busy) {
                Text("Восстановить")
            }
        } else {
            Button(onClick = edit, enabled = !busy) {
                Text("Редактировать")
            }
            OutlinedButton(onClick = archive, enabled = !busy) { Text("В архив") }
        }
    }
}

@Composable
private fun metric(label: String, value: Int) {
    Column(Modifier.width(168.dp).background(sidebarColor, MaterialTheme.shapes.medium).padding(16.dp)) {
        Text(
            value.toString(),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private val headerColor = Color(0xFF28497D)
private val sidebarColor = Color(0xFFF3F6FB)
private val selectedColor = Color(0xFFDCE9FF)
