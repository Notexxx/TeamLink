package ru.teamlink.client

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

enum class ConnectionStatus(val message: String) {
    READY("Сервер и база данных доступны. Вход проверяется отдельно."),
    DATABASE("Сервер отвечает, но база данных недоступна."),
    MISSING("Проверка состояния недоступна. Уточните адрес сервера TeamLink."),
    INVALID("Получен неожиданный ответ. Проверьте адрес и версию сервера."),
    ADDRESS("Укажите HTTPS-адрес сервера или http://localhost:8080"),
    UNREACHABLE("Не удалось подключиться. Проверьте адрес и сеть."),
    TEST_MODE("В тестовом режиме подключение к серверу не проверяется."),
}

@Composable
internal fun connectionCheck(api: ApiClient, address: String, enabled: Boolean) {
    key(address.trim(), enabled) {
        val scope = rememberCoroutineScope()
        var checking by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<ConnectionStatus?>(null) }
        Column {
            TextButton(
                enabled = enabled && address.isNotBlank() && !checking,
                onClick = {
                    checking = true
                    result = null
                    scope.launch {
                        try {
                            result = api.probe(address)
                        } finally {
                            checking = false
                        }
                    }
                },
            ) { Text(if (checking) "Проверяем подключение…" else "Проверить подключение") }
            result?.let { status ->
                val colors = MaterialTheme.colorScheme
                Text(
                    status.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (status == ConnectionStatus.READY) colors.primary else colors.error,
                )
            }
        }
    }
}
