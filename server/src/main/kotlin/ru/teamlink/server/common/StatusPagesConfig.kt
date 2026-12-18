package ru.teamlink.server.common

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import ru.teamlink.shared.dto.ErrorResponse
import io.ktor.server.plugins.BadRequestException as KtorBadRequestException

fun Application.configureStatusPages() {
    install(StatusPages) {
        exception<ApiException> { call, cause ->
            call.respond(
                status = cause.status,
                message = ErrorResponse(code = cause.code, message = cause.message),
            )
        }

        exception<KtorBadRequestException> { call, _ ->
            call.respond(
                status = HttpStatusCode.BadRequest,
                message = ErrorResponse(code = "INVALID_REQUEST", message = "Некорректный формат запроса."),
            )
        }

        exception<Throwable> { call, cause ->
            call.application.log.error("Unhandled exception while processing request", cause)
            call.respond(
                status = HttpStatusCode.InternalServerError,
                message = ErrorResponse(code = "INTERNAL_ERROR", message = "Внутренняя ошибка сервера."),
            )
        }
    }
}
