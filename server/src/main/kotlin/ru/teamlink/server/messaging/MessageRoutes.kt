package ru.teamlink.server.messaging

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.JWT_WS_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ReadMessages

fun Route.messageRoutes(
    messageService: MessageService,
    realtimeHub: RealtimeHub,
) {
    authenticate(JWT_AUTH_NAME) {
        get(ApiPaths.MESSAGES) {
            val actor = call.requireAuthenticatedUser()
            val peerId = call.requirePositiveLongQuery("with", "Укажите корректный параметр with.")
            val limit = call.parseLimitQuery()
            val beforeId = call.parseOptionalPositiveLongQuery("before", "Некорректный параметр before.")

            val history = messageService.getDialog(
                actor = actor,
                peerId = peerId,
                limit = limit,
                beforeId = beforeId,
            )
            call.respond(HttpStatusCode.OK, history)
        }

        post(ApiPaths.MESSAGES) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<OutgoingMessage>()
            val sent = messageService.sendMessage(actor, request)
            val status = if (sent.created) HttpStatusCode.Created else HttpStatusCode.OK
            call.respond(status, sent.message)
        }

        patch(ApiPaths.MESSAGE_READ) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<ReadMessages>()
            messageService.markRead(actor, request)
            call.respond(HttpStatusCode.NoContent)
        }
    }

    authenticate(JWT_WS_AUTH_NAME) {
        webSocket(ApiPaths.WS) {
            val actor = call.requireAuthenticatedUser()
            realtimeHub.register(actor.id, this)
            try {
                for (frame in incoming) {
                    if (frame is Frame.Close) break
                }
            } finally {
                withContext(NonCancellable) {
                    realtimeHub.unregister(actor.id, this@webSocket)
                }
            }
        }
    }
}

private fun ApplicationCall.requirePositiveLongQuery(name: String, errorMessage: String): Long =
    request.queryParameters[name]?.toLongOrNull()?.takeIf { it > 0L }
        ?: throw BadRequestException(errorMessage)

private fun ApplicationCall.parseLimitQuery(): Int {
    val raw = request.queryParameters["limit"] ?: return MessageService.DEFAULT_LIMIT
    return raw.toIntOrNull()
        ?: throw BadRequestException("Параметр limit должен быть целым числом.")
}

private fun ApplicationCall.parseOptionalPositiveLongQuery(name: String, errorMessage: String): Long? {
    val raw = request.queryParameters[name] ?: return null
    return raw.toLongOrNull()?.takeIf { it > 0L }
        ?: throw BadRequestException(errorMessage)
}
