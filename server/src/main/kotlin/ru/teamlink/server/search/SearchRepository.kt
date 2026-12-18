package ru.teamlink.server.search

import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.LongColumnType
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SearchHit
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

fun interface SearchRepository {
    fun search(
        userId: Long,
        isAdmin: Boolean,
        query: String,
        limitPerKind: Int,
    ): List<SearchHit>
}

class ExposedSearchRepository : SearchRepository {
    override fun search(
        userId: Long,
        isAdmin: Boolean,
        query: String,
        limitPerKind: Int,
    ): List<SearchHit> = transaction {
        val likePattern = escapeLikePattern(query)
        val ranked = buildList {
            addAll(searchProjects(userId, isAdmin, likePattern, limitPerKind))
            addAll(searchTopics(userId, isAdmin, query, limitPerKind))
            addAll(searchComments(userId, isAdmin, query, likePattern, limitPerKind))
            addAll(searchLetters(userId, query, likePattern, limitPerKind))
            addAll(searchMessages(userId, query, limitPerKind))
        }
        ranked
            .sortedWith(
                compareByDescending<RankedHit> { it.rank }
                    .thenBy { it.kindOrder }
                    .thenByDescending { it.hit.target.id },
            )
            .take(MAX_TOTAL_RESULTS)
            .map { it.hit }
    }

    private fun JdbcTransaction.searchProjects(
        userId: Long,
        isAdmin: Boolean,
        likePattern: String,
        limit: Int,
    ): List<RankedHit> {
        val access = projectAccessClause(isAdmin, userId)
        val sql = """
            SELECT p.id, p.name, p.description
            FROM projects p
            WHERE (p.name ILIKE ? ESCAPE '\' OR p.description ILIKE ? ESCAPE '\')
              ${access.sql}
            ORDER BY p.id DESC
            LIMIT ?
        """.trimIndent()
        val args = buildList<Pair<IColumnType<*>, Any?>> {
            add(TextColumnType() to likePattern)
            add(TextColumnType() to likePattern)
            addAll(access.args)
            add(IntegerColumnType() to limit)
        }
        return queryHits(sql, args) { rs ->
            val id = rs.getLong("id")
            val name = rs.getString("name")
            val description = rs.getString("description")
            RankedHit(
                rank = PROJECT_MATCH_RANK,
                kindOrder = ResultKind.PROJECT.ordinal,
                hit = SearchHit(
                    target = Destination(kind = ResultKind.PROJECT, id = id, projectId = id),
                    title = name,
                    preview = truncatePreview(description),
                    context = "Проект",
                ),
            )
        }
    }

    private fun JdbcTransaction.searchTopics(
        userId: Long,
        isAdmin: Boolean,
        query: String,
        limit: Int,
    ): List<RankedHit> {
        val access = projectAccessClause(isAdmin, userId)
        val sql = """
            SELECT t.id, t.project_id, t.title, t.body, p.name AS project_name,
                   ts_rank(
                       to_tsvector('russian', coalesce(t.title, '') || ' ' || coalesce(t.body, '')),
                       plainto_tsquery('russian', ?)
                   ) AS rank
            FROM topics t
            JOIN projects p ON p.id = t.project_id
            WHERE to_tsvector('russian', coalesce(t.title, '') || ' ' || coalesce(t.body, ''))
                  @@ plainto_tsquery('russian', ?)
              ${access.sql}
            ORDER BY rank DESC, t.id DESC
            LIMIT ?
        """.trimIndent()
        val args = buildList<Pair<IColumnType<*>, Any?>> {
            add(TextColumnType() to query)
            add(TextColumnType() to query)
            addAll(access.args)
            add(IntegerColumnType() to limit)
        }
        return queryHits(sql, args) { rs ->
            val topicId = rs.getLong("id")
            val projectId = rs.getLong("project_id")
            RankedHit(
                rank = rs.getDouble("rank"),
                kindOrder = ResultKind.TOPIC.ordinal,
                hit = SearchHit(
                    target = Destination(
                        kind = ResultKind.TOPIC,
                        id = topicId,
                        projectId = projectId,
                        topicId = topicId,
                    ),
                    title = rs.getString("title"),
                    preview = truncatePreview(rs.getString("body")),
                    context = rs.getString("project_name"),
                ),
            )
        }
    }

    private fun JdbcTransaction.searchComments(
        userId: Long,
        isAdmin: Boolean,
        query: String,
        likePattern: String,
        limit: Int,
    ): List<RankedHit> {
        val access = projectAccessClause(isAdmin, userId)
        val sql = """
            SELECT c.id, c.topic_id, t.project_id, t.title AS topic_title,
                   p.name AS project_name, u.full_name AS author_name, c.body,
                   (SELECT string_agg(a.file_name, ', ' ORDER BY a.id)
                    FROM attachments a
                    WHERE a.comment_id = c.id AND a.file_name ILIKE ? ESCAPE '\') AS matched_files,
                   ts_rank(
                       to_tsvector('russian', coalesce(c.body, '')),
                       plainto_tsquery('russian', ?)
                   ) AS rank
            FROM comments c
            JOIN topics t ON t.id = c.topic_id
            JOIN projects p ON p.id = t.project_id
            JOIN users u ON u.id = c.author_id
            WHERE (
                to_tsvector('russian', coalesce(c.body, '')) @@ plainto_tsquery('russian', ?)
                OR EXISTS (
                    SELECT 1 FROM attachments a
                    WHERE a.comment_id = c.id AND a.file_name ILIKE ? ESCAPE '\'
                )
            )
              ${access.sql}
            ORDER BY rank DESC, c.id DESC
            LIMIT ?
        """.trimIndent()
        val args = buildList<Pair<IColumnType<*>, Any?>> {
            add(TextColumnType() to likePattern)
            add(TextColumnType() to query)
            add(TextColumnType() to query)
            add(TextColumnType() to likePattern)
            addAll(access.args)
            add(IntegerColumnType() to limit)
        }
        return queryHits(sql, args) { rs ->
            val commentId = rs.getLong("id")
            val projectId = rs.getLong("project_id")
            val topicId = rs.getLong("topic_id")
            val matchedFiles = rs.getString("matched_files")
            val rank = computeRank(rs.getDouble("rank"), matchedFiles)
            RankedHit(
                rank = rank,
                kindOrder = ResultKind.COMMENT.ordinal,
                hit = SearchHit(
                    target = Destination(
                        kind = ResultKind.COMMENT,
                        id = commentId,
                        projectId = projectId,
                        topicId = topicId,
                    ),
                    title = rs.getString("topic_title"),
                    preview = buildPreviewWithFiles(matchedFiles, rs.getString("body")),
                    context = "${rs.getString("project_name")} · ${rs.getString("author_name")}",
                ),
            )
        }
    }

    private fun JdbcTransaction.searchLetters(
        userId: Long,
        query: String,
        likePattern: String,
        limit: Int,
    ): List<RankedHit> {
        val sql = """
            SELECT l.id, l.subject, l.body, u.full_name AS sender_name,
                   (SELECT string_agg(a.file_name, ', ' ORDER BY a.id)
                    FROM attachments a
                    WHERE a.letter_id = l.id AND a.file_name ILIKE ? ESCAPE '\') AS matched_files,
                   ts_rank(
                       to_tsvector('russian', coalesce(l.subject, '') || ' ' || coalesce(l.body, '')),
                       plainto_tsquery('russian', ?)
                   ) AS rank
            FROM letters l
            JOIN users u ON u.id = l.sender_id
            WHERE (
                l.sender_id = ?
                OR EXISTS (
                    SELECT 1 FROM letter_recipients lr
                    WHERE lr.letter_id = l.id AND lr.user_id = ?
                )
            )
              AND (
                to_tsvector('russian', coalesce(l.subject, '') || ' ' || coalesce(l.body, ''))
                    @@ plainto_tsquery('russian', ?)
                OR EXISTS (
                    SELECT 1 FROM attachments a
                    WHERE a.letter_id = l.id AND a.file_name ILIKE ? ESCAPE '\'
                )
            )
            ORDER BY rank DESC, l.id DESC
            LIMIT ?
        """.trimIndent()
        val args = listOf<Pair<IColumnType<*>, Any?>>(
            TextColumnType() to likePattern,
            TextColumnType() to query,
            LongColumnType() to userId,
            LongColumnType() to userId,
            TextColumnType() to query,
            TextColumnType() to likePattern,
            IntegerColumnType() to limit,
        )
        return queryHits(sql, args) { rs ->
            val letterId = rs.getLong("id")
            val matchedFiles = rs.getString("matched_files")
            RankedHit(
                rank = computeRank(rs.getDouble("rank"), matchedFiles),
                kindOrder = ResultKind.MAIL.ordinal,
                hit = SearchHit(
                    target = Destination(kind = ResultKind.MAIL, id = letterId),
                    title = rs.getString("subject"),
                    preview = buildPreviewWithFiles(matchedFiles, rs.getString("body")),
                    context = rs.getString("sender_name"),
                ),
            )
        }
    }

    private fun JdbcTransaction.searchMessages(
        userId: Long,
        query: String,
        limit: Int,
    ): List<RankedHit> {
        val sql = """
            SELECT dm.id, dm.body, dm.sent_at,
                   CASE WHEN dm.sender_id = ? THEN dm.recipient_id ELSE dm.sender_id END AS peer_id,
                   u.full_name AS peer_name,
                   ts_rank(
                       to_tsvector('russian', coalesce(dm.body, '')),
                       plainto_tsquery('russian', ?)
                   ) AS rank
            FROM direct_messages dm
            JOIN users u ON u.id = CASE WHEN dm.sender_id = ? THEN dm.recipient_id ELSE dm.sender_id END
            WHERE (dm.sender_id = ? OR dm.recipient_id = ?)
              AND to_tsvector('russian', coalesce(dm.body, '')) @@ plainto_tsquery('russian', ?)
            ORDER BY rank DESC, dm.id DESC
            LIMIT ?
        """.trimIndent()
        val args = listOf<Pair<IColumnType<*>, Any?>>(
            LongColumnType() to userId,
            TextColumnType() to query,
            LongColumnType() to userId,
            LongColumnType() to userId,
            LongColumnType() to userId,
            TextColumnType() to query,
            IntegerColumnType() to limit,
        )
        return queryHits(sql, args) { rs ->
            val messageId = rs.getLong("id")
            val peerId = rs.getLong("peer_id")
            val sentAt = rs.getObject("sent_at", OffsetDateTime::class.java)
            RankedHit(
                rank = rs.getDouble("rank"),
                kindOrder = ResultKind.MESSAGE.ordinal,
                hit = SearchHit(
                    target = Destination(kind = ResultKind.MESSAGE, id = messageId, peerId = peerId),
                    title = rs.getString("peer_name"),
                    preview = truncatePreview(rs.getString("body")),
                    context = formatTimestamp(sentAt),
                ),
            )
        }
    }

    private fun <T> JdbcTransaction.queryHits(
        sql: String,
        args: List<Pair<IColumnType<*>, Any?>>,
        mapper: (ResultSet) -> T,
    ): List<T> {
        val result = mutableListOf<T>()
        exec(sql, args) { rs ->
            while (rs.next()) {
                result.add(mapper(rs))
            }
        }
        return result
    }

    private fun projectAccessClause(isAdmin: Boolean, userId: Long): SqlClause =
        if (isAdmin) {
            SqlClause(sql = "", args = emptyList())
        } else {
            SqlClause(
                sql = """
                    AND (
                        p.owner_id = ?
                        OR EXISTS (
                            SELECT 1 FROM project_members pm
                            WHERE pm.project_id = p.id AND pm.user_id = ? AND pm.is_active = TRUE
                        )
                    )
                """.trimIndent(),
                args = listOf(LongColumnType() to userId, LongColumnType() to userId),
            )
        }

    private data class SqlClause(
        val sql: String,
        val args: List<Pair<IColumnType<*>, Any?>>,
    )

    private data class RankedHit(
        val rank: Double,
        val kindOrder: Int,
        val hit: SearchHit,
    )

    private companion object {
        const val MAX_TOTAL_RESULTS = 100
        const val PROJECT_MATCH_RANK = 0.4
        const val FILE_MATCH_MIN_RANK = 0.5
        const val MAX_PREVIEW_LENGTH = 240
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

        fun computeRank(ftsRank: Double, matchedFiles: String?): Double =
            if (!matchedFiles.isNullOrBlank()) maxOf(ftsRank, FILE_MATCH_MIN_RANK) else ftsRank

        fun formatTimestamp(value: OffsetDateTime?): String =
            value?.withOffsetSameInstant(ZoneOffset.UTC)?.format(TIME_FORMAT) ?: ""

        fun buildPreviewWithFiles(matchedFiles: String?, body: String): String {
            val snippet = truncatePreview(body)
            return if (matchedFiles.isNullOrBlank()) {
                snippet
            } else {
                truncatePreview("$matchedFiles · $snippet")
            }
        }

        fun truncatePreview(raw: String): String {
            val normalized = raw.replace(Regex("\\s+"), " ").trim()
            return if (normalized.length <= MAX_PREVIEW_LENGTH) {
                normalized
            } else {
                normalized.take(MAX_PREVIEW_LENGTH - 1).trimEnd() + "…"
            }
        }
    }
}

internal fun escapeLikePattern(raw: String): String = buildString {
    append('%')
    raw.forEach { ch ->
        when (ch) {
            '\\', '%', '_' -> {
                append('\\')
                append(ch)
            }

            else -> append(ch)
        }
    }
    append('%')
}
