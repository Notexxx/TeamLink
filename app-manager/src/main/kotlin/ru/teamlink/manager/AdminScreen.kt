package ru.teamlink.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.client.AdminFailure
import ru.teamlink.client.ApiClient
import ru.teamlink.client.ClientSession
import ru.teamlink.client.Screen
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import java.io.IOException

internal class AdminScreen(
    api: ApiClient,
    private val session: ClientSession,
    private val logout: () -> Unit,
) : Screen(api) {
    private val admin = api.admin(session)
    private var users by mutableStateOf(emptyList<UserDto>())
    private var query by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var editor by mutableStateOf(false)
    private var transfer by mutableStateOf<List<ProjectDto>?>(null)
    private var selected by mutableStateOf<UserDto?>(null)
    private var issued by mutableStateOf<CreateUserRequest?>(null)

    @Composable
    override fun Content() {
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { load() }
        val visible = users.filter { it.fullName.contains(query.trim(), true) || it.email.contains(query.trim(), true) }
        Column(Modifier.fillMaxSize().background(adminBackground)) {
            Row(
                Modifier.fillMaxWidth().background(Color.White).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Сотрудники", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { scope.launch { load() } }, enabled = !busy) { Text("Обновить") }
                Button(onClick = { edit(null) }, enabled = !busy) { Text("+ Сотрудник") }
                TextButton(onClick = logout) { Text("Выйти") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(
                        query,
                        { query = it },
                        Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Поиск по ФИО или e-mail") },
                    )
                    TextButton(onClick = { scope.launch { loadTransfer() } }, enabled = !busy) {
                        Text("Передать проект")
                    }
                    if (!editor && transfer == null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (visible.isEmpty() && !busy && error == null) Text("Сотрудники не найдены")
                }
                items(visible, key = { it.id }) { row -> accountRow(row) }
            }
        }
        if (editor) {
            accountForm(selected, busy, error, ::cancel) { new, changes ->
                scope.launch { save(new, changes) }
            }
        }
        issued?.let { result -> passwordNotice(result) { issued = null } }
        transfer?.let { rows ->
            transferDialog(rows, users, busy, error, close = {
                transfer = null
                error = null
            }) { id, ownerId -> scope.launch { transferProject(id, ownerId) } }
        }
    }

    private suspend fun loadTransfer() = request {
        users = admin.users()
        transfer = admin.projects()
    }

    private suspend fun transferProject(id: Long, ownerId: Long) = request {
        admin.transfer(id, ownerId)
        transfer = null
    }

    @Composable
    private fun accountRow(user: UserDto) {
        val self = user.id == session.user.id
        val status = when {
            !user.isActive -> "Заблокирован"
            user.loginLocked() -> "Вход временно заблокирован"
            else -> "Активен"
        }
        Surface(shape = MaterialTheme.shapes.medium) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(user.fullName, fontWeight = FontWeight.SemiBold)
                    Text(user.email, style = MaterialTheme.typography.bodySmall)
                }
                Text(roleName(user.role), color = MaterialTheme.colorScheme.primary)
                Text(status)
                if (self) {
                    Text("Это вы")
                } else {
                    TextButton(onClick = { edit(user) }, enabled = !busy) { Text("Изменить") }
                }
            }
        }
    }

    private fun edit(user: UserDto?) {
        selected = user
        error = null
        editor = true
    }

    private fun cancel() {
        editor = false
        error = null
    }

    private suspend fun load() = request {
        users = emptyList()
        users = admin.users()
    }

    private suspend fun save(new: CreateUserRequest?, changes: UpdateUserRequest?) = request {
        val saved = if (new != null) {
            admin.create(new).also { issued = new }
        } else {
            admin.change(checkNotNull(selected).id, checkNotNull(changes))
        }
        users = listOf(saved) + users.filterNot { it.id == saved.id }
        query = ""
        editor = false
    }

    private suspend fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        try {
            action()
        } catch (failure: AdminFailure) {
            currentCoroutineContext().ensureActive()
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            error = "Не удалось связаться с сервером. Проверьте подключение."
        } finally {
            busy = false
        }
    }
}

private val adminBackground = Color(0xFFF3F6FB)
