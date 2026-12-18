package ru.teamlink.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import ru.teamlink.client.choice
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.model.Role

@Composable
internal fun transferDialog(
    projects: List<ProjectDto>,
    users: List<UserDto>,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    save: (Long, Long) -> Unit,
) {
    var selected by remember { mutableStateOf<ProjectDto?>(null) }
    var manager by remember(selected) { mutableStateOf<UserDto?>(null) }
    val project = selected
    val target = manager
    val names = users.associate { it.id to it.fullName }
    val candidates = users.availableManagers(project?.ownerId)
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Передача проекта") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (projects.isEmpty()) Text("Нет доступных проектов")
                val options = projects.map { it to "${it.name} · ${names[it.ownerId] ?: it.ownerId}" }
                choice(project?.name ?: "Выберите проект", options, !busy) { selected = it }
                if (project != null) {
                    Text("Владелец — ${names[project.ownerId] ?: project.ownerId}")
                    if (candidates.isEmpty()) Text("Нет других активных менеджеров")
                    val people = candidates.map { it to "${it.fullName} · ${it.email}" }
                    choice(target?.fullName ?: "Новый владелец", people, !busy) { manager = it }
                }
                if (project != null && target != null) {
                    Text("Передать «${project.name}» сотруднику ${target.fullName} (${target.email})?")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (project != null && target != null) {
                Button(onClick = { save(project.id, target.id) }, enabled = !busy) { Text("Подтвердить передачу") }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Отмена") } },
    )
}

private fun List<UserDto>.availableManagers(owner: Long?) =
    filter { it.role == Role.MANAGER && it.isActive && it.id != owner }
