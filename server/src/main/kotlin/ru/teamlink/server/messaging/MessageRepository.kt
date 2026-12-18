package ru.teamlink.server.messaging

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.db.tables.DirectMessages
import java.time.OffsetDateTime

interface MessageRepository {
    fun findDialog(
        userId: Long,
        peerId: Long,
        limit: Int,
        beforeId: Long? = null,
    ): List<DirectMessageRecord>

    fun saveIdempotent(data: NewDirectMessageData): SendMessageResult

    fun markIncomingAsRead(
        recipientId: Long,
        senderId: Long,
        throughId: Long,
        readAt: OffsetDateTime,
    ): Int

    fun countUnreadBySender(recipientId: Long): Map<Long, Int>
}

class ExposedMessageRepository : MessageRepository {
    override fun findDialog(
        userId: Long,
        peerId: Long,
        limit: Int,
        beforeId: Long?,
    ): List<DirectMessageRecord> = transaction {
        val betweenPeers = ((DirectMessages.senderId eq userId) and (DirectMessages.recipientId eq peerId)) or
            ((DirectMessages.senderId eq peerId) and (DirectMessages.recipientId eq userId))
        val condition = if (beforeId != null) {
            betweenPeers and (DirectMessages.id less beforeId)
        } else {
            betweenPeers
        }

        DirectMessages.selectAll()
            .where { condition }
            .orderBy(DirectMessages.id to SortOrder.DESC)
            .limit(limit)
            .map { it.toDirectMessageRecord() }
            .reversed()
    }

    override fun saveIdempotent(data: NewDirectMessageData): SendMessageResult = transaction {
        val inserted = DirectMessages.insertIgnore {
            it[senderId] = data.senderId
            it[recipientId] = data.recipientId
            it[clientId] = data.clientId
            it[body] = data.body
            it[sentAt] = data.sentAt
        }
        val created = inserted.insertedCount > 0
        val record = DirectMessages.selectAll()
            .where { (DirectMessages.senderId eq data.senderId) and (DirectMessages.clientId eq data.clientId) }
            .single()
            .toDirectMessageRecord()
        SendMessageResult(record = record, created = created)
    }

    override fun markIncomingAsRead(
        recipientId: Long,
        senderId: Long,
        throughId: Long,
        readAt: OffsetDateTime,
    ): Int = transaction {
        val condition = (DirectMessages.senderId eq senderId) and
            (DirectMessages.recipientId eq recipientId) and
            DirectMessages.readAt.isNull() and
            (DirectMessages.id lessEq throughId)

        DirectMessages.update({ condition }) {
            it[DirectMessages.readAt] = readAt
        }
    }

    override fun countUnreadBySender(recipientId: Long): Map<Long, Int> = transaction {
        val unreadCount = DirectMessages.id.count()
        DirectMessages
            .select(DirectMessages.senderId, unreadCount)
            .where { (DirectMessages.recipientId eq recipientId) and DirectMessages.readAt.isNull() }
            .groupBy(DirectMessages.senderId)
            .associate { row ->
                row[DirectMessages.senderId].value to row[unreadCount].toInt()
            }
    }
}

private fun ResultRow.toDirectMessageRecord(): DirectMessageRecord = DirectMessageRecord(
    id = this[DirectMessages.id].value,
    senderId = this[DirectMessages.senderId].value,
    recipientId = this[DirectMessages.recipientId].value,
    clientId = this[DirectMessages.clientId],
    body = this[DirectMessages.body],
    sentAt = this[DirectMessages.sentAt],
    readAt = this[DirectMessages.readAt],
)
