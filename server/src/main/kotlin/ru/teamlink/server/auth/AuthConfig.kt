package ru.teamlink.server.auth

import io.ktor.http.HttpStatusCode
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.JWTAuthenticationProvider
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.response.respond
import ru.teamlink.shared.dto.ErrorResponse

const val JWT_AUTH_NAME = "auth-jwt"
const val JWT_WS_AUTH_NAME = "auth-jwt-ws"

fun Application.configureAuthentication(
    jwtService: JwtService,
    userRepository: UserRepository,
) {
    install(Authentication) {
        jwt(JWT_AUTH_NAME) {
            configureJwtProvider(jwtService, userRepository)
        }

        jwt(JWT_WS_AUTH_NAME) {
            authHeader { call ->
                val queryToken = call.request.queryParameters["token"]?.takeIf { it.isNotBlank() }
                if (queryToken != null) {
                    HttpAuthHeader.Single("Bearer", queryToken)
                } else {
                    call.request.parseAuthorizationHeader()
                }
            }
            configureJwtProvider(jwtService, userRepository)
        }
    }
}

private fun JWTAuthenticationProvider.Config.configureJwtProvider(
    jwtService: JwtService,
    userRepository: UserRepository,
) {
    realm = jwtService.realm
    verifier(jwtService.buildVerifier())
    validate { credential ->
        val tokenVersion = jwtService.extractTokenVersion(credential)
        jwtService.extractUserId(credential)
            ?.let(userRepository::findById)
            ?.takeIf { it.isActive && it.tokenVersion == tokenVersion }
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
