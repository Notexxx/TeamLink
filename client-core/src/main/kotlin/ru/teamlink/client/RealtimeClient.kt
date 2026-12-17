package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSocketException
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.encodeURLParameter
import io.ktor.websocket.Frame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import ru.teamlink.shared.api.ApiPaths
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

internal sealed interface LiveEvent {
    data object Refresh : LiveEvent
    data class Retry(val seconds: Int) : LiveEvent
}

internal class RealtimeClient(http: HttpClient, origin: String, token: String) {
    val events: Flow<LiveEvent> = channelFlow {
        val socket = origin.replaceFirst("http", "ws") + ApiPaths.WS
        var pause = 1
        while (isActive) {
            try {
                http.webSocket("$socket?token=${token.encodeURLParameter()}") {
                    pause = 1
                    send(LiveEvent.Refresh)
                    for (frame in incoming) if (frame is Frame.Text) send(LiveEvent.Refresh)
                }
            } catch (_: CancellationException) {
                ensureActive()
            } catch (_: WebSocketException) {
                // На сервере может быть доступен только REST.
            } catch (_: IOException) {
                // Повторяем подключение до ухода с экрана.
            }
            send(LiveEvent.Retry(pause))
            delay(pause.seconds)
            pause = (pause * 2).coerceAtMost(MAX_PAUSE)
        }
    }.conflate()

    private companion object {
        const val MAX_PAUSE = 30
    }
}
