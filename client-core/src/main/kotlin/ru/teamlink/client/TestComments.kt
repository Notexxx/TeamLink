package ru.teamlink.client

import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.model.TopicStatus
import kotlin.time.Clock

internal class TestComments {
    private val files = TestFiles()
    private val rows = mutableMapOf<Long, List<Comment>>()
    private var nextId = 1L
    private val seen = mutableMapOf<Pair<Long, Long>, Long>()
    private val seededThrough = mutableMapOf<Long, Long>()

    fun seed(topic: Topic, manager: TopicAuthor, count: Int) {
        rows[topic.id] = List(count) {
            Comment(nextId++, manager, "Уточнение №${it + 1}", topic.lastActivityAt)
        }
        seededThrough[topic.id] = rows[topic.id]?.lastOrNull()?.id ?: 0L
    }

    fun unread(user: Long, topics: List<Topic>, includeSeeded: Boolean) = topics.sumOf { topic ->
        val baseline = if (includeSeeded) 0L else seededThrough[topic.id] ?: 0L
        val through = maxOf(seen[user to topic.id] ?: 0L, baseline)
        rows[topic.id].orEmpty().count { it.id > through && it.author.id != user }
    }

    fun forUser(
        user: CurrentUser,
        access: suspend (Long, Boolean) -> Topic,
        touch: suspend (Long, Long) -> Unit,
    ): CommentApi = object : CommentApi {
        override val attachments = files.access { fileId ->
            val owner = rows.entries.find { (_, comments) ->
                comments.any { row -> row.files.any { it.id == fileId } }
            }
            if (owner == null) {
                false
            } else {
                access(owner.key, false)
                true
            }
        }

        override suspend fun list(topicId: Long): List<Comment> {
            access(topicId, false)
            return rows[topicId].orEmpty()
        }

        override suspend fun markRead(topicId: Long, through: Long) {
            if (list(topicId).none { it.id == through }) throw ProjectFailure("Комментарий недоступен.")
            val key = user.id to topicId
            seen[key] = maxOf(through, seen[key] ?: 0L)
        }

        override suspend fun add(topicId: Long, body: String, files: List<PendingFile>): Comment {
            validateReply(body, files)
            writable(topicId)
            val attached = attachments.upload(files).map(this@TestComments.files::metadata)
            writable(topicId)
            val row = Comment(
                nextId++,
                TopicAuthor(user.id, user.fullName),
                body.trim(),
                Clock.System.now(),
                files = attached,
            )
            rows[topicId] = rows[topicId].orEmpty() + row
            touch(topicId, row.id)
            return row
        }

        override suspend fun edit(id: Long, body: String): Comment {
            validateReply(body)
            val (topicId, comments) = rows.entries.find { (_, list) -> list.any { it.id == id } }
                ?: throw ProjectFailure("Комментарий не найден.")
            writable(topicId)
            val old = comments.single { it.id == id }
            if (old.author.id != user.id) throw ProjectFailure("Можно изменять только свои комментарии.")
            val row = old.copy(body = body.trim(), editedAt = Clock.System.now())
            rows[topicId] = comments.map { if (it.id == id) row else it }
            touch(topicId, row.id)
            return row
        }

        private suspend fun writable(id: Long) {
            if (access(id, true).status != TopicStatus.OPEN) throw ProjectFailure("Тема закрыта.")
        }
    }
}
