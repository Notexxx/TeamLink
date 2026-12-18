package ru.teamlink.server.mail

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.SendLetter

fun Route.mailRoutes(mailService: MailService) {
    authenticate(JWT_AUTH_NAME) {
        get(ApiPaths.folder(sent = false)) {
            val actor = call.requireAuthenticatedUser()
            call.respond(HttpStatusCode.OK, mailService.listInbox(actor))
        }

        get(ApiPaths.folder(sent = true)) {
            val actor = call.requireAuthenticatedUser()
            call.respond(HttpStatusCode.OK, mailService.listSent(actor))
        }

        post(ApiPaths.MAIL) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<SendLetter>()
            val created = mailService.sendLetter(actor, request)
            call.respond(HttpStatusCode.Created, created)
        }

        get("${ApiPaths.MAIL}/{id}") {
            val actor = call.requireAuthenticatedUser()
            val letterId = call.requirePositiveLongParam("id", "Некорректный идентификатор письма.")
            val letter = mailService.getLetter(actor, letterId)
            call.respond(HttpStatusCode.OK, letter)
        }
    }
}

private fun ApplicationCall.requirePositiveLongParam(name: String, errorMessage: String): Long =
    parameters[name]?.toLongOrNull()?.takeIf { it > 0L }
        ?: throw BadRequestException(errorMessage)
