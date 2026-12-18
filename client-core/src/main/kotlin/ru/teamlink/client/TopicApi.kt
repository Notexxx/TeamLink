package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft

interface TopicApi {
    suspend fun category(projectId: Long, id: Long?, change: CategoryChange): TopicCategory
    val comments: CommentApi
    suspend fun categories(projectId: Long): List<TopicCategory>
    suspend fun list(projectId: Long): List<Topic>
    suspend fun create(projectId: Long, draft: TopicDraft): Topic
    suspend fun update(topicId: Long, change: TopicChange): Topic
}

internal class KtorTopics(
    private val http: HttpClient,
    private val origin: String,
    private val token: String,
) : TopicApi {
    override val comments: CommentApi = KtorComments(http, origin, token)

    override suspend fun category(projectId: Long, id: Long?, change: CategoryChange): TopicCategory {
        change.error(emptyList(), id)?.let { throw ProjectFailure(it) }
        val response = if (id == null) {
            http.post(origin + ApiPaths.categories(projectId)) {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(change)
            }
        } else {
            http.patch(origin + ApiPaths.category(id)) {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(change)
            }
        }
        return response.result("Такая категория уже есть.")
    }

    override suspend fun categories(projectId: Long): List<TopicCategory> =
        http.get(origin + ApiPaths.categories(projectId)) { bearerAuth(token) }.result(TOPIC_CONFLICT)

    override suspend fun list(projectId: Long): List<Topic> =
        http.get(origin + ApiPaths.topics(projectId)) { bearerAuth(token) }.result(TOPIC_CONFLICT)

    override suspend fun create(projectId: Long, draft: TopicDraft): Topic {
        draft.titleError()?.let { throw ProjectFailure(it) }
        return http.post(origin + ApiPaths.topics(projectId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(draft)
        }.result(TOPIC_CONFLICT)
    }

    override suspend fun update(topicId: Long, change: TopicChange): Topic =
        http.patch(origin + ApiPaths.topic(topicId)) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(change)
        }.result(TOPIC_CONFLICT)
}

private const val TOPIC_CONFLICT = "Данные проекта изменились. Обновите список тем."
