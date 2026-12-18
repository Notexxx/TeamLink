package ru.teamlink.server.auth

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.response.respond
import ru.teamlink.shared.dto.ErrorResponse

const val JWT_AUTH_NAME = "auth-jwt"

fun Application.configureAuthentication(
    jwtService: JwtService,
    userRepository: UserRepository,
) {
    install(Authentication) {
        jwt(JWT_AUTH_NAME) {
            realm = jwtService.realm
            verifier(jwtService.buildVerifier())
            validate { credential ->
                jwtService.extractUserId(credential)
                    ?.let(userRepository::findById)
                    ?.takeIf { it.isActive }
                    ?.let { AuthenticatedUser(id = it.id, email = it.email, role = it.role) }
            }
            challenge { _, _ ->
                call.respond(
                    status = HttpStatusCode.Unauthorized,
                    message = ErrorResponse(
                        code = "UNAUTHORIZED",
                        message = "Требуется действующий токен авторизации.",
                    ),
                )
            }
        }
    }
}
