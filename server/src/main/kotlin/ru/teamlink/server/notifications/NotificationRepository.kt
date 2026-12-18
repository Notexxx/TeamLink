package ru.teamlink.server.notifications

import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import ru.teamlink.server.db.tables.Notifications

interface NotificationRepository {
    fun findByUser(userId: Long, limit: Int): List<NotificationRecord>
    fun createBatch(items: List<NewNotificationData>): List<NotificationRecord>
    fun markRead(userId: Long, ids: Set<Long>): Int
}

class ExposedNotificationRepository(
    private val json: Json = Json { ignoreUnknownKeys = true },
) : NotificationRepository {
    private val logger = LoggerFactory.getLogger(ExposedNotificationRepository::class.java)

    override fun findByUser(userId: Long, limit: Int): List<NotificationRecord> = transaction {
        Notifications.selectAll()
            .where { Notifications.userId eq userId }
            .orderBy(Notifications.id to SortOrder.DESC)
            .limit(limit)
            .mapNotNull { row -> row.toRecordOrNull(json, logger) }
    }

    override fun createBatch(items: List<NewNotificationData>): List<NotificationRecord> {
        if (items.isEmpty()) return emptyList()
        return transaction {
            val insertedRows = Notifications.batchInsert(items) { item ->
                this[Notifications.userId] = item.userId
                this[Notifications.type] = item.type
                this[Notifications.payload] = json.encodeToString(item.payload)
                this[Notifications.isRead] = false
                this[Notifications.createdAt] = item.createdAt
            }
            insertedRows.zip(items) { row, item ->
                NotificationRecord(
                    id = row[Notifications.id].value,
                    userId = item.userId,
                    type = item.type,
                    payload = item.payload,
                    isRead = false,
                    createdAt = item.createdAt,
                )
            }
        }
    }

    override fun markRead(userId: Long, ids: Set<Long>): Int {
        if (ids.isEmpty()) return 0
        return transaction {
            Notifications.update({
                (Notifications.userId eq userId) and
                    (Notifications.id inList ids) and
                    (Notifications.isRead eq false)
            }) { statement ->
                statement[isRead] = true
            }
        }
    }
}

private fun ResultRow.toRecordOrNull(
    json: Json,
    logger: org.slf4j.Logger,
): NotificationRecord? {
    val id = this[Notifications.id].value
    val rawPayload = this[Notifications.payload]
    val payload = runCatching { json.decodeFromString<NotificationPayload>(rawPayload) }
        .onFailure { error ->
            logger.warn("Пропущено уведомление id={} с некорректным payload: {}", id, error.message)
        }
        .getOrNull()
        ?: return null

    return NotificationRecord(
        id = id,
        userId = this[Notifications.userId].value,
        type = this[Notifications.type],
        payload = payload,
        isRead = this[Notifications.isRead],
        createdAt = this[Notifications.createdAt],
    )
}
