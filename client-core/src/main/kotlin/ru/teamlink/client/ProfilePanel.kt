package ru.teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import java.io.IOException

@Composable
internal fun profilePanel(api: ProfileApi, session: ClientSession, logout: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val mandatory = session.user.mustChangePassword
    fun save(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
                ensureActive()
                logout()
            } catch (issue: ProjectFailure) {
                if (issue.expired) logout() else error = issue.reason
            } catch (_: IOException) {
                error = "Не удалось связаться с сервером. Повторите попытку."
            } finally {
                busy = false
            }
        }
    }
    Column(
        Modifier.widthIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val label = if (mandatory) "Смените начальный пароль" else "Мой профиль"
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = logout, enabled = !busy) { Text("Выйти") }
        }
        Text("После сохранения войдите заново с актуальными данными.")
        if (!mandatory) {
            personalFields(session.user, busy) { save { api.update(session, it) } }
        }
        passwordFields(mandatory, busy) { save { api.password(session, it) } }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun personalFields(user: CurrentUser, busy: Boolean, save: (ProfileChange) -> Unit) {
    var name by remember { mutableStateOf(user.fullName) }
    var position by remember { mutableStateOf(user.position) }
    var notify by remember { mutableStateOf(user.emailNotify) }
    OutlinedTextField(
        name,
        { name = it },
        Modifier.fillMaxWidth(),
        enabled = !busy,
        label = { Text("ФИО") },
        singleLine = true,
    )
    OutlinedTextField(
        position,
        { position = it },
        Modifier.fillMaxWidth(),
        enabled = !busy,
        label = { Text("Должность") },
        singleLine = true,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(notify, { notify = it }, enabled = !busy)
        Text("Получать уведомления по почте")
    }
    val request = ProfileChange(name.trim(), position.trim(), notify)
    val validation = request.error()
    if (validation != null) Text(validation, color = MaterialTheme.colorScheme.error)
    Button(onClick = { save(request) }, enabled = !busy && validation == null) { Text("Сохранить профиль") }
}

@Composable
private fun passwordFields(mandatory: Boolean, busy: Boolean, save: (PasswordChange) -> Unit) {
    val old = remember { TextFieldState() }
    val next = remember { TextFieldState() }
    val confirmation = remember { TextFieldState() }
    secretField(old, if (mandatory) "Начальный пароль" else "Текущий пароль", busy)
    secretField(next, "Новый пароль", busy)
    secretField(confirmation, "Подтвердите новый пароль", busy)
    val matching = next.text.contentEquals(confirmation.text)
    if (!matching && confirmation.text.isNotEmpty()) Text("Пароли не совпадают")
    Button(
        onClick = {
            val change = PasswordChange(old.text.toString(), next.text.toString())
            old.clearText()
            next.clearText()
            confirmation.clearText()
            save(change)
        },
        enabled = !busy && old.text.isNotBlank() && next.text.isNotBlank() && matching,
    ) { Text("Сменить пароль") }
}

@Composable
private fun secretField(state: TextFieldState, label: String, busy: Boolean) {
    OutlinedSecureTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        enabled = !busy,
        label = { Text(label) },
        textObfuscationMode = TextObfuscationMode.Hidden,
    )
}
