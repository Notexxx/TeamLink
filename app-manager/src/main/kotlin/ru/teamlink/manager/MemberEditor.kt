package ru.teamlink.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.client.ProjectApi
import ru.teamlink.client.ProjectFailure
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import java.io.IOException

private class MemberEditor(val project: ProjectDto, private val api: ProjectApi, val logout: () -> Unit) {
    var candidates by mutableStateOf(emptyList<Contact>())
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var removing by mutableStateOf<ProjectMemberDto?>(null)

    suspend fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            action()
        } catch (failure: ProjectFailure) {
            currentCoroutineContext().ensureActive()
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            error = "Не удалось связаться с сервером."
        } finally {
            busy = false
        }
    }

    suspend fun load(members: List<ProjectMemberDto>) = request {
        val existing = members.map { it.userId }.toSet()
        candidates = api.directory().filter { it.id !in existing }
    }

    suspend fun save(id: Long, add: Boolean, done: (Boolean) -> Unit) = request {
        api.setMember(project.id, id, add)
        done(true)
    }
}

@Composable
internal fun memberEditor(
    project: ProjectDto,
    api: ProjectApi,
    members: List<ProjectMemberDto>,
    logout: () -> Unit,
    done: (Boolean) -> Unit,
) {
    val state = remember(project.id) { MemberEditor(project, api, logout) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(project.id) { state.load(members) }
    val remove = state.removing
    AlertDialog(
        onDismissRequest = { if (!state.busy) done(false) },
        title = { Text(if (remove == null) "Состав проекта" else "Исключить участника?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (remove == null) {
                    directory(state, members, done)
                } else {
                    Text("${remove.fullName} потеряет доступ к темам и файлам. Комментарии сохранятся.")
                }
            }
        },
        confirmButton = {
            if (remove != null) {
                Button(
                    onClick = { scope.launch { state.save(remove.userId, false, done) } },
                    enabled = !state.busy,
                ) { Text("Исключить") }
            }
        },
        dismissButton = { TextButton(onClick = { done(false) }, enabled = !state.busy) { Text("Отмена") } },
    )
}

@Composable
private fun directory(state: MemberEditor, members: List<ProjectMemberDto>, done: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    fun matches(name: String, email: String) = name.contains(query.trim(), true) || email.contains(query.trim(), true)
    OutlinedTextField(query, { query = it }, label = { Text("ФИО или e-mail") }, singleLine = true)
    LazyColumn(Modifier.height(320.dp)) {
        item { Text("Доступные сотрудники", style = MaterialTheme.typography.titleMedium) }
        val candidates = state.candidates.filter { matches(it.fullName, it.email) }
        if (candidates.isEmpty() && !state.busy) item { Text("Нет доступных сотрудников") }
        items(candidates) { person ->
            staffRow(person.fullName, person.email, "Добавить", !state.busy) {
                scope.launch { state.save(person.id, true, done) }
            }
        }
        item { Text("В проекте", style = MaterialTheme.typography.titleMedium) }
        items(members.filter { it.userId != state.project.ownerId && matches(it.fullName, it.email) }) { person ->
            staffRow(person.fullName, person.email, "Исключить", !state.busy) { state.removing = person }
        }
    }
}

@Composable
private fun staffRow(name: String, email: String, label: String, enabled: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name)
            Text(email, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = action, enabled = enabled) { Text(label) }
    }
}
