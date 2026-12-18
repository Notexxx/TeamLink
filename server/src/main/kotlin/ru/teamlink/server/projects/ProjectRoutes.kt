package ru.teamlink.server.projects

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.UpdateProjectRequest

@Serializable
private data class PatchProjectPayload(
    val name: String? = null,
    val description: String? = null,
    val isArchived: Boolean? = null,
    val ownerId: Long? = null,
)

fun Route.projectRoutes(projectService: ProjectService) {
    authenticate(JWT_AUTH_NAME) {
        get(ApiPaths.PROJECTS) {
            val actor = call.requireAuthenticatedUser()
            val scopeAll = call.request.queryParameters["scope"] == "all"
            call.respond(HttpStatusCode.OK, projectService.listProjects(actor, scopeAll))
        }

        post(ApiPaths.PROJECTS) {
            val actor = call.requireAuthenticatedUser()
            val request = call.receive<CreateProjectRequest>()
            val created = projectService.createProject(actor, request)
            call.respond(HttpStatusCode.Created, created)
        }

        patch("${ApiPaths.PROJECTS}/{id}") {
            val actor = call.requireAuthenticatedUser()
            val projectId = call.requirePathLong("id", "Некорректный идентификатор проекта.")
            val payload = call.receive<PatchProjectPayload>()
            val updated = if (payload.ownerId != null) {
                val hasEditFields = payload.name != null || payload.description != null || payload.isArchived != null
                if (hasEditFields) {
                    throw BadRequestException("Передачу владения нельзя совмещать с редактированием проекта.")
                }
                projectService.transferProject(actor, projectId, payload.ownerId)
            } else {
                projectService.updateProject(
                    actor = actor,
                    projectId = projectId,
                    request = UpdateProjectRequest(payload.name, payload.description, payload.isArchived),
                )
            }
            call.respond(HttpStatusCode.OK, updated)
        }

        get(ApiPaths.PROJECT_MEMBERS) {
            val actor = call.requireAuthenticatedUser()
            val projectId = call.requirePathLong("id", "Некорректный идентификатор проекта.")
            call.respond(HttpStatusCode.OK, projectService.listMembers(actor, projectId))
        }

        post("${ApiPaths.PROJECT_MEMBERS}/{user_id}") {
            val actor = call.requireAuthenticatedUser()
            val projectId = call.requirePathLong("id", "Некорректный идентификатор проекта.")
            val targetUserId = call.requirePathLong("user_id", "Некорректный идентификатор пользователя.")
            val added = projectService.addMember(actor, projectId, targetUserId)
            call.respond(HttpStatusCode.Created, added)
        }

        delete("${ApiPaths.PROJECT_MEMBERS}/{user_id}") {
            val actor = call.requireAuthenticatedUser()
            val projectId = call.requirePathLong("id", "Некорректный идентификатор проекта.")
            val targetUserId = call.requirePathLong("user_id", "Некорректный идентификатор пользователя.")
            projectService.removeMember(actor, projectId, targetUserId)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

private fun ApplicationCall.requirePathLong(name: String, errorMessage: String): Long =
    parameters[name]?.toLongOrNull() ?: throw BadRequestException(errorMessage)
