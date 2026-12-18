package ru.teamlink.server.discussions

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import ru.teamlink.server.auth.JWT_AUTH_NAME
import ru.teamlink.server.auth.requireAuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.EditComment
import ru.teamlink.shared.dto.ReadComments
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.TopicStatus

fun Route.discussionRoutes(
    categoryService: CategoryService,
    topicService: TopicService,
    commentService: CommentService,
) {
    authenticate(JWT_AUTH_NAME) {
        categoryRoutes(categoryService)
        topicRoutes(topicService)
        commentRoutes(commentService)
    }
}

private fun Route.categoryRoutes(categoryService: CategoryService) {
    get("${ApiPaths.PROJECTS}/{id}/categories") {
        val actor = call.requireAuthenticatedUser()
        val projectId = call.requirePathId("id", "Некорректный идентификатор проекта.")
        call.respond(HttpStatusCode.OK, categoryService.listCategories(actor, projectId))
    }

    post("${ApiPaths.PROJECTS}/{id}/categories") {
        val actor = call.requireAuthenticatedUser()
        val projectId = call.requirePathId("id", "Некорректный идентификатор проекта.")
        val request = call.receive<CategoryChange>()
        val created = categoryService.createCategory(actor, projectId, request)
        call.respond(HttpStatusCode.Created, created)
    }

    patch("${ApiPaths.API_V1}/categories/{id}") {
        val actor = call.requireAuthenticatedUser()
        val categoryId = call.requirePathId("id", "Некорректный идентификатор категории.")
        val request = call.receive<CategoryChange>()
        val updated = categoryService.updateCategory(actor, categoryId, request)
        call.respond(HttpStatusCode.OK, updated)
    }
}

private fun Route.topicRoutes(topicService: TopicService) {
    get("${ApiPaths.PROJECTS}/{id}/topics") {
        val actor = call.requireAuthenticatedUser()
        val projectId = call.requirePathId("id", "Некорректный идентификатор проекта.")
        val filter = call.parseTopicFilter()
        call.respond(HttpStatusCode.OK, topicService.listTopics(actor, projectId, filter))
    }

    post("${ApiPaths.PROJECTS}/{id}/topics") {
        val actor = call.requireAuthenticatedUser()
        val projectId = call.requirePathId("id", "Некорректный идентификатор проекта.")
        val request = call.receive<TopicDraft>()
        val created = topicService.createTopic(actor, projectId, request)
        call.respond(HttpStatusCode.Created, created)
    }

    patch("${ApiPaths.API_V1}/topics/{id}") {
        val actor = call.requireAuthenticatedUser()
        val topicId = call.requirePathId("id", "Некорректный идентификатор темы.")
        val request = call.receive<TopicChange>()
        val updated = topicService.updateTopic(actor, topicId, request)
        call.respond(HttpStatusCode.OK, updated)
    }
}

private fun Route.commentRoutes(commentService: CommentService) {
    get("${ApiPaths.API_V1}/topics/{id}/comments") {
        val actor = call.requireAuthenticatedUser()
        val topicId = call.requirePathId("id", "Некорректный идентификатор темы.")
        call.respond(HttpStatusCode.OK, commentService.listComments(actor, topicId))
    }

    post("${ApiPaths.API_V1}/topics/{id}/comments") {
        val actor = call.requireAuthenticatedUser()
        val topicId = call.requirePathId("id", "Некорректный идентификатор темы.")
        val request = call.receive<AddComment>()
        val created = commentService.addComment(actor, topicId, request)
        call.respond(HttpStatusCode.Created, created)
    }

    patch("${ApiPaths.API_V1}/topics/{id}/comments/read") {
        val actor = call.requireAuthenticatedUser()
        val topicId = call.requirePathId("id", "Некорректный идентификатор темы.")
        val request = call.receive<ReadComments>()
        commentService.markRead(actor, topicId, request)
        call.respond(HttpStatusCode.NoContent)
    }

    patch("${ApiPaths.API_V1}/comments/{id}") {
        val actor = call.requireAuthenticatedUser()
        val commentId = call.requirePathId("id", "Некорректный идентификатор комментария.")
        val request = call.receive<EditComment>()
        val updated = commentService.editComment(actor, commentId, request)
        call.respond(HttpStatusCode.OK, updated)
    }
}

private fun ApplicationCall.requirePathId(name: String, errorMessage: String): Long =
    parameters[name]?.toLongOrNull() ?: throw BadRequestException(errorMessage)

private fun ApplicationCall.parseTopicFilter(): TopicFilter {
    val rawCategory = request.queryParameters["category"]?.takeIf { it.isNotBlank() }
    val categoryId = rawCategory?.let {
        it.toLongOrNull() ?: throw BadRequestException("Некорректный параметр фильтра category.")
    }

    val rawStatus = request.queryParameters["status"]?.takeIf { it.isNotBlank() }
    val status = rawStatus?.let { value ->
        TopicStatus.entries.find { it.name.equals(value, ignoreCase = true) }
            ?: throw BadRequestException("Некорректный параметр фильтра status.")
    }

    return TopicFilter(categoryId = categoryId, status = status)
}
