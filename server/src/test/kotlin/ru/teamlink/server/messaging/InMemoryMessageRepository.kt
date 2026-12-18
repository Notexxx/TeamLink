package ru.teamlink.server.messaging

import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class InMemoryMessageRepository : MessageRepository {
    private val sequence = AtomicLong(0L)
    private val messages = mutableListOf<DirectMessageRecord>()
    private val bySenderClient = mutableMapOf<Pair<Long, UUID>, DirectMessageRecord>()

    @Synchronized
    override fun findDialog(
        userId: Long,
        peerId: Long,
        limit: Int,
        beforeId: Long?,
    ): List<DirectMessageRecord> = messages
        .asSequence()
        .filter { record ->
            val inDialog = (record.senderId == userId && record.recipientId == peerId) ||
                (record.senderId == peerId && record.recipientId == userId)
            inDialog && (beforeId == null || record.id < beforeId)
        }
        .sortedByDescending { it.id }
        .take(limit)
        .toList()
        .reversed()

    @Synchronized
    override fun saveIdempotent(data: NewDirectMessageData): SendMessageResult {
        val key = data.senderId to data.clientId
        bySenderClient[key]?.let { existing ->
            return SendMessageResult(record = existing, created = false)
        }
        val record = DirectMessageRecord(
            id = sequence.incrementAndGet(),
            senderId = data.senderId,
            recipientId = data.recipientId,
            clientId = data.clientId,
            body = data.body,
            sentAt = data.sentAt,
            readAt = null,
        )
        messages += record
        bySenderClient[key] = record
        return SendMessageResult(record = record, created = true)
    }

    @Synchronized
    override fun markIncomingAsRead(
        recipientId: Long,
        senderId: Long,
        throughId: Long,
        readAt: OffsetDateTime,
    ): Int {
        var count = 0
        for (index in messages.indices) {
            val current = messages[index]
            val matches = current.senderId == senderId &&
                current.recipientId == recipientId &&
                current.readAt == null &&
                current.id <= throughId
            if (matches) {
                val updated = current.copy(readAt = readAt)
                messages[index] = updated
                bySenderClient[updated.senderId to updated.clientId] = updated
                count++
            }
        }
        return count
    }

    @Synchronized
    override fun countUnreadBySender(recipientId: Long): Map<Long, Int> = messages
        .filter { it.recipientId == recipientId && it.readAt == null }
        .groupingBy { it.senderId }
        .eachCount()
}
