package ru.teamlink.client

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SearchHit

private fun checkedQuery(query: String): String {
    searchHint(query)?.let { throw ProjectFailure(it) }
    return query.trim()
}

internal fun interface SearchApi {
    suspend fun find(session: ClientSession, query: String): List<SearchHit>
}

internal class KtorSearch(private val http: HttpClient) : SearchApi {
    override suspend fun find(session: ClientSession, query: String): List<SearchHit> {
        val text = checkedQuery(query)
        return http.get(origin(session.server) + ApiPaths.SEARCH) {
            bearerAuth(session.token)
            parameter("q", text)
        }.result("Уточните поисковый запрос.")
    }
}

internal class TestSearch(private val client: DesktopApi) : SearchApi {
    override suspend fun find(session: ClientSession, query: String): List<SearchHit> = buildList {
        val text = checkedQuery(query)
        addAll(projectHits(session, text))
        val box = client.mail(session)
        for (row in box.mail(false) + box.mail(true)) {
            val preview = matchingText(text, row.body, row.files)
            if (preview != null || row.subject.contains(text, true)) {
                val target = Destination(ResultKind.MAIL, row.id)
                add(SearchHit(target, row.subject, preview ?: row.body, row.sender.fullName))
            }
        }
        val chat = client.chat(session)
        for (person in chat.contacts()) {
            var page = chat.history(person.id)
            while (page.isNotEmpty()) {
                page.filter { it.body.contains(text, true) }.forEach {
                    val target = Destination(ResultKind.MESSAGE, it.id, peerId = person.id)
                    add(SearchHit(target, person.fullName, it.body, timeLabel(it.sentAt)))
                }
                if (page.size < HISTORY_PAGE) break
                page = chat.history(person.id, page.minOf { it.id })
            }
        }
    }

    private suspend fun projectHits(session: ClientSession, text: String): List<SearchHit> = buildList {
        val api = client.topics(session)
        for (project in client.myProjects(session)) {
            for (topic in api.list(project.id)) {
                if (topic.title.contains(text, true) || topic.body.contains(text, true)) {
                    val target = Destination(ResultKind.TOPIC, topic.id, project.id, topic.id)
                    add(SearchHit(target, topic.title, topic.body, project.name))
                }
                for (note in api.comments.list(topic.id)) {
                    val preview = matchingText(text, note.body, note.files) ?: continue
                    val target = Destination(ResultKind.COMMENT, note.id, project.id, topic.id)
                    add(SearchHit(target, topic.title, preview, "${project.name} · ${note.author.fullName}"))
                }
            }
        }
    }
}

private fun matchingText(query: String, body: String, files: List<Attachment>): String? {
    val matches = files.filter { it.name.contains(query, true) }
    if (matches.isNotEmpty()) return matches.joinToString { it.name } + " · " + body
    return body.takeIf { it.contains(query, true) }
}
