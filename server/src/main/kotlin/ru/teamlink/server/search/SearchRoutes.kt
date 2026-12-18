package ru.teamlink.server.search

import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.shared.api.ApiPaths

fun Route.searchRoutes(searchService: SearchService) {
    authenticate(JWT_AUTH_NAME) {
        get(ApiPaths.SEARCH) {
            val actor = call.requireAuthenticatedUser()
            val query = call.request.queryParameters["q"]
            call.respond(HttpStatusCode.OK, searchService.search(actor, query))
        }
    }
}
