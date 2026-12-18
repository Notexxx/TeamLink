package ru.teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.teamlink.shared.dto.CurrentUser

internal class LoginScreen(
    api: ApiClient,
    private val auth: AuthStore,
    private val title: String,
    private val testMode: Boolean,
) : Screen(api) {
    private var server by mutableStateOf(auth.initialServer)

    @Composable
    override fun Content() {
        val state by auth.status.collectAsState()
        val enabled = state !is AuthState.SigningIn
        val scope = rememberCoroutineScope()
        var email by remember { mutableStateOf("") }
        val password = remember { TextFieldState() }
        val canLogin = enabled && server.isNotBlank() && email.isNotBlank() && password.text.isNotEmpty()
        val submit: () -> Unit = {
            if (canLogin) {
                val secret = password.text.toString()
                password.clearText()
                scope.launch { auth.login(server, email, secret) }
            }
        }
        AccountCard(title) {
            Text("Вход в учётную запись", style = MaterialTheme.typography.titleMedium)
            if (testMode) {
                Text(
                    "Тестовый режим · пароль test\nЛогин — manager, executor или admin с доменом @teamlink.test",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                OutlinedTextField(
                    server,
                    { server = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Адрес сервера") },
                    supportingText = { Text("После входа оба приложения запомнят адрес.") },
                    singleLine = true,
                    enabled = enabled,
                )
                connectionCheck(api, server, enabled)
            }
            OutlinedTextField(
                email,
                { email = it },
                Modifier.fillMaxWidth(),
                label = { Text("Электронная почта") },
                singleLine = true,
                enabled = enabled,
            )
            OutlinedSecureTextField(
                state = password,
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                    val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (enter && event.type == KeyEventType.KeyUp) submit()
                    enter
                },
                label = { Text("Пароль") },
                enabled = enabled,
                textObfuscationMode = TextObfuscationMode.Hidden,
            )
            (state as? AuthState.SignedOut)?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = submit, modifier = Modifier.fillMaxWidth(), enabled = canLogin) {
                Text(if (enabled) "Войти" else "Выполняется вход…")
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
internal fun AccountPanel(title: String, user: CurrentUser, logout: () -> Unit) {
    AccountCard(title) {
        Text(user.fullName, style = MaterialTheme.typography.titleLarge)
        Button(onClick = logout, modifier = Modifier.fillMaxWidth()) { Text("Выйти") }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun AccountCard(title: String, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)) {
        Box(Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 3.dp) {
                Column(
                    Modifier.widthIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    content()
                }
            }
        }
    }
}
