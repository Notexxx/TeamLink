package ru.teamlink.server.notifications

import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.MarkNotices

fun Route.notificationRoutes(notificationService: NotificationService) {
    authenticate(JWT_AUTH_NAME) {
        get(ApiPaths.NOTICES) {
            val actor = call.requireAuthenticatedUser()
            call.respond(HttpStatusCode.OK, notificationService.listNotifications(actor))
        }

        patch(ApiPaths.NOTICES) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<MarkNotices>()
            notificationService.markRead(actor, request)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
