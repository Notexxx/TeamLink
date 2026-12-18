package ru.teamlink.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.dto.error
import ru.teamlink.shared.model.Role
import java.util.UUID
import kotlin.time.Clock

internal fun UserDto.loginLocked() = lockedUntil?.let { it > Clock.System.now() } == true

internal fun roleName(role: Role) = when (role) {
    Role.ADMIN -> "Администратор"
    Role.MANAGER -> "Менеджер"
    Role.EXECUTOR -> "Исполнитель"
}

@Composable
internal fun accountForm(
    user: UserDto?,
    busy: Boolean,
    error: String?,
    cancel: () -> Unit,
    save: (CreateUserRequest?, UpdateUserRequest?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(user?.role ?: Role.EXECUTOR) }
    var active by remember { mutableStateOf(user?.isActive ?: true) }
    var unlock by remember { mutableStateOf(false) }
    val password = remember(user) { if (user == null) UUID.randomUUID().toString() else null }
    val new = password?.let { CreateUserRequest(email.trim(), name.trim(), it, role) }
    val changes = user?.changes(role, active, unlock)
    val problem = new?.error() ?: changes?.error(self = false)
    AlertDialog(
        onDismissRequest = { if (!busy) cancel() },
        title = { Text(user?.fullName ?: "Новый сотрудник") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (user == null) {
                    accountField("ФИО", name, busy) { name = it }
                    accountField("E-mail", email, busy) { email = it }
                } else {
                    Text(user.email)
                    option("Доступ разрешён", active, busy) { active = it }
                    if (user.loginLocked()) {
                        option("Снять временную блокировку", unlock, busy) { unlock = it }
                    }
                }
                Text("Роль", style = MaterialTheme.typography.labelLarge)
                Role.entries.forEach { item ->
                    FilterChip(role == item, { role = item }, { Text(roleName(item)) }, enabled = !busy)
                }
                if (!active) Text("При блокировке сотрудник потеряет доступ ко всем сеансам.")
                formError(error, problem, new)
            }
        },
        confirmButton = {
            Button(onClick = { save(new, changes) }, enabled = !busy && problem == null) {
                Text(if (user == null) "Создать" else "Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = cancel, enabled = !busy) { Text("Отмена") } },
    )
}

private fun UserDto.changes(selected: Role, active: Boolean, unlock: Boolean) = UpdateUserRequest(
    role = selected.takeIf { it != role },
    isActive = active.takeIf { it != isActive },
    unlock = true.takeIf { unlock },
)

@Composable
private fun formError(error: String?, problem: String?, new: CreateUserRequest?) {
    val message = error ?: problem?.takeIf { !new?.email.isNullOrEmpty() }
    if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun accountField(label: String, value: String, busy: Boolean, change: (String) -> Unit) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        enabled = !busy,
        label = { Text(label) },
        singleLine = true,
    )
}

@Composable
private fun option(label: String, value: Boolean, busy: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value, change, enabled = !busy)
        Text(label)
    }
}

@Composable
internal fun passwordNotice(created: CreateUserRequest, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Начальный пароль") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(created.email)
                SelectionContainer { Text(created.password, fontFamily = FontFamily.Monospace) }
                Text("Передайте пароль сотруднику по защищённому каналу. После закрытия он больше не появится.")
            }
        },
        confirmButton = { Button(onClick = dismiss) { Text("Закрыть") } },
    )
}
