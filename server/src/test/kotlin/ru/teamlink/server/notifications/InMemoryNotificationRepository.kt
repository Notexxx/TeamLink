package ru.teamlink.server.notifications

import java.util.concurrent.atomic.AtomicLong

class InMemoryNotificationRepository : NotificationRepository {
    private val nextId = AtomicLong(1L)
    private val storage = mutableListOf<NotificationRecord>()

    override fun findByUser(userId: Long, limit: Int): List<NotificationRecord> =
        storage
            .filter { it.userId == userId }
            .sortedByDescending { it.id }
            .take(limit)

    override fun createBatch(items: List<NewNotificationData>): List<NotificationRecord> =
        items.map { item ->
            val record = NotificationRecord(
                id = nextId.getAndIncrement(),
                userId = item.userId,
                type = item.type,
                payload = item.payload,
                isRead = false,
                createdAt = item.createdAt,
            )
            storage.add(record)
            record
        }

    override fun markRead(userId: Long, ids: Set<Long>): Int {
        var updated = 0
        for (index in storage.indices) {
            val current = storage[index]
            if (current.userId == userId && current.id in ids && !current.isRead) {
                storage[index] = current.copy(isRead = true)
                updated++
            }
        }
        return updated
    }
}
