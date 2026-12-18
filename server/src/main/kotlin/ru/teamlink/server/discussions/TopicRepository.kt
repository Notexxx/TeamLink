package ru.teamlink.server.discussions

import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.db.tables.Comments
import ru.teamlink.server.db.tables.Topics
import ru.teamlink.server.db.tables.Users
import ru.teamlink.shared.model.TopicStatus
import java.time.OffsetDateTime

interface TopicRepository {
    fun findByProject(projectId: Long, filter: TopicFilter = TopicFilter()): List<TopicRecord>
    fun findById(id: Long): TopicRecord?
    fun create(data: NewTopicData): TopicRecord
    fun update(id: Long, data: UpdateTopicData): TopicRecord?
}

class ExposedTopicRepository : TopicRepository {
    override fun findByProject(projectId: Long, filter: TopicFilter): List<TopicRecord> = transaction {
        val rows = (Topics innerJoin Users)
            .selectAll()
            .where { buildTopicWhere(projectId, filter) }
            .toList()

        loadTopicRecords(rows)
            .sortedWith(compareByDescending<TopicRecord> { it.lastActivityAt }.thenByDescending { it.id })
    }

    override fun findById(id: Long): TopicRecord? = transaction {
        val row = (Topics innerJoin Users)
            .selectAll()
            .where { Topics.id eq id }
            .singleOrNull()
            ?: return@transaction null
        loadTopicRecords(listOf(row)).single()
    }

    override fun create(data: NewTopicData): TopicRecord = transaction {
        val topicId = Topics.insertAndGetId {
            it[projectId] = data.projectId
            it[categoryId] = data.categoryId
            it[authorId] = data.authorId
            it[title] = data.title
            it[body] = data.body
            it[status] = TopicStatus.OPEN
        }.value

        val row = (Topics innerJoin Users)
            .selectAll()
            .where { Topics.id eq topicId }
            .single()
        loadTopicRecords(listOf(row)).single()
    }

    override fun update(id: Long, data: UpdateTopicData): TopicRecord? = transaction {
        val hasChanges = listOf(data.title, data.body, data.categoryId, data.status).any { it != null }
        if (!hasChanges) {
            val existing = (Topics innerJoin Users)
                .selectAll()
                .where { Topics.id eq id }
                .singleOrNull()
                ?: return@transaction null
            return@transaction loadTopicRecords(listOf(existing)).single()
        }

        val updatedCount = Topics.update({ Topics.id eq id }) { statement ->
            data.title?.let { statement[title] = it }
            data.body?.let { statement[body] = it }
            data.categoryId?.let { statement[categoryId] = it }
            data.status?.let { statement[status] = it }
        }
        if (updatedCount == 0) {
            null
        } else {
            val row = (Topics innerJoin Users)
                .selectAll()
                .where { Topics.id eq id }
                .singleOrNull()
                ?: return@transaction null
            loadTopicRecords(listOf(row)).single()
        }
    }
}

private fun buildTopicWhere(projectId: Long, filter: TopicFilter): Op<Boolean> {
    var condition: Op<Boolean> = Topics.projectId eq projectId
    filter.categoryId?.let { categoryId ->
        condition = condition and (Topics.categoryId eq categoryId)
    }
    filter.status?.let { status ->
        condition = condition and (Topics.status eq status)
    }
    return condition
}

private fun loadTopicRecords(rows: List<ResultRow>): List<TopicRecord> {
    if (rows.isEmpty()) return emptyList()

    val topicIds = rows.map { it[Topics.id].value }
    val maxCreated = Comments.createdAt.max()
    val maxEdited = Comments.editedAt.max()

    val commentActivity = Comments
        .select(Comments.topicId, maxCreated, maxEdited)
        .where { Comments.topicId inList topicIds }
        .groupBy(Comments.topicId)
        .associate { row ->
            val latest = maxTimestamp(row[maxCreated], row[maxEdited])
            row[Comments.topicId].value to latest
        }

    return rows.map { row ->
        val topicId = row[Topics.id].value
        val createdAt = row[Topics.createdAt]
        val lastActivity = maxTimestamp(createdAt, commentActivity[topicId]) ?: createdAt
        TopicRecord(
            id = topicId,
            projectId = row[Topics.projectId].value,
            categoryId = row[Topics.categoryId].value,
            authorId = row[Topics.authorId].value,
            authorName = row[Users.fullName],
            title = row[Topics.title],
            body = row[Topics.body],
            status = row[Topics.status],
            createdAt = createdAt,
            lastActivityAt = lastActivity,
        )
    }
}

private fun maxTimestamp(first: OffsetDateTime?, second: OffsetDateTime?): OffsetDateTime? = when {
    first == null -> second
    second == null -> first
    first.isAfter(second) -> first
    else -> second
}
