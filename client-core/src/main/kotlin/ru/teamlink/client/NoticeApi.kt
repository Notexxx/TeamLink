package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.MarkNotices
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.model.NotificationType
import kotlin.time.Clock

internal interface NoticeApi {
    suspend fun list(session: ClientSession): List<Notice>
    suspend fun mark(session: ClientSession, ids: Set<Long>)
}

internal class KtorNotices(private val http: HttpClient) : NoticeApi {
    override suspend fun list(session: ClientSession): List<Notice> =
        http.get(origin(session.server) + ApiPaths.NOTICES) { bearerAuth(session.token) }.result(CONFLICT)

    override suspend fun mark(session: ClientSession, ids: Set<Long>) {
        val response = http.patch(origin(session.server) + ApiPaths.NOTICES) {
            bearerAuth(session.token)
            contentType(ContentType.Application.Json)
            setBody(MarkNotices(ids))
        }
        if (!response.status.isSuccess()) response.result<Unit>(CONFLICT)
    }

    private companion object {
        const val CONFLICT = "Обновите список уведомлений."
    }
}

internal class TestNotices(private val valid: (ClientSession) -> Boolean) : NoticeApi {
    private val byUser = mutableMapOf<Long, MutableList<Notice>>()
    private var next = 1L
    val revision = MutableStateFlow(0)

    fun emit(user: Long, type: NotificationType, text: String, target: Destination) {
        val row = Notice(next++, type, text, Clock.System.now(), target)
        byUser.getOrPut(user) { mutableListOf() }.add(0, row)
        revision.value++
    }

    fun revoke(user: Long, project: Long) {
        byUser[user]?.removeIf { it.target.projectId == project }
        revision.value++
    }

    override suspend fun list(session: ClientSession): List<Notice> {
        if (!valid(session)) throw ProjectFailure("Войдите заново.", expired = true)
        return byUser[session.user.id].orEmpty().toList()
    }

    override suspend fun mark(session: ClientSession, ids: Set<Long>) {
        if (!valid(session)) throw ProjectFailure("Войдите заново.", expired = true)
        byUser[session.user.id]?.replaceAll { if (it.id in ids) it.copy(read = true) else it }
        revision.value++
    }
}
