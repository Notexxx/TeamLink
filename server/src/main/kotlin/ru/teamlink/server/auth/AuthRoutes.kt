package ru.teamlink.server.auth

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.UnauthorizedException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import ru.teamlink.shared.dto.UpdateUserRequest

fun Route.authRoutes(
    authService: AuthService,
    userService: UserService,
) {
    post(ApiPaths.LOGIN) {
        val request = call.receive<LoginRequest>()
        val response = authService.login(request)
        call.respond(HttpStatusCode.OK, response)
    }

    authenticate(JWT_AUTH_NAME) {
        get(ApiPaths.ME) {
            val actor = call.requireAuthenticatedUser()
            call.respond(HttpStatusCode.OK, authService.getCurrentUser(actor))
        }

        patch(ApiPaths.ME) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<ProfileChange>()
            authService.updateProfile(actor, request)
            call.respond(HttpStatusCode.NoContent)
        }

        patch(ApiPaths.PASSWORD) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<PasswordChange>()
            authService.changePassword(actor, request)
            call.respond(HttpStatusCode.NoContent)
        }

        get(ApiPaths.CONTACTS) {
            val actor = call.requireAuthenticatedUser()
            call.respond(HttpStatusCode.OK, userService.listContacts(actor))
        }

        get(ApiPaths.USERS) {
            val actor = call.requireAuthenticatedUser()
            call.respond(HttpStatusCode.OK, userService.listUsers(actor))
        }

        post(ApiPaths.USERS) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<CreateUserRequest>()
            val created = userService.createUser(actor, request)
            call.respond(HttpStatusCode.Created, created)
        }

        patch("${ApiPaths.USERS}/{id}") {
            val actor = call.requireAuthenticatedUser()
            val targetId = call.parameters["id"]?.toLongOrNull()
                ?: throw BadRequestException("Некорректный идентификатор пользователя.")
            val request = call.receive<UpdateUserRequest>()
            val updated = userService.updateUser(actor, targetId, request)
            call.respond(HttpStatusCode.OK, updated)
        }
    }
}

fun ApplicationCall.requireAuthenticatedUser(): AuthenticatedUser =
    principal<AuthenticatedUser>() ?: throw UnauthorizedException("Требуется авторизация.")
