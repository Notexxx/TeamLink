package ru.teamlink.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.DUPLICATE_PROJECT
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.projectNameError

@Composable
internal fun projectEditor(
    original: ProjectDto?,
    owned: List<ProjectDto>,
    busy: Boolean,
    error: String?,
    dismiss: () -> Unit,
    save: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var description by remember { mutableStateOf(original?.description.orEmpty()) }
    var submittedName by remember { mutableStateOf<String?>(null) }
    val issue = projectNameError(name, owned, original?.id)
    val duplicate = error == DUPLICATE_PROJECT && submittedName == name
    val fieldError = if (duplicate) DUPLICATE_PROJECT else issue.takeIf { submittedName != null }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        containerColor = Color.White,
        title = { Text(if (original == null) "Новый проект" else "Редактирование проекта") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название проекта") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    isError = fieldError != null,
                )
                if (fieldError != null) Text(fieldError, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 7,
                    enabled = !busy,
                )
                if (error != null && error != DUPLICATE_PROJECT) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    submittedName = name
                    if (issue == null) save(name.trim(), description.trim())
                },
                enabled = !busy,
            ) { Text(if (original == null) "Создать" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Отмена") } },
    )
}
