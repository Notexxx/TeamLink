package ru.teamlink.server.auth

import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicLong

class InMemoryUserRepository : UserRepository {
    private val sequence = AtomicLong(0L)
    private val storage = LinkedHashMap<Long, UserRecord>()

    override fun findById(id: Long): UserRecord? = storage[id]

    override fun findByIds(ids: Set<Long>): List<UserRecord> =
        ids.mapNotNull { storage[it] }.sortedBy { it.id }

    override fun findByEmail(email: String): UserRecord? =
        storage.values.firstOrNull { it.email == email }

    override fun findAll(): List<UserRecord> =
        storage.values.sortedBy { it.id }

    override fun create(data: NewUserData): UserRecord {
        val id = sequence.incrementAndGet()
        val record = UserRecord(
            id = id,
            email = data.email,
            fullName = data.fullName,
            passwordHash = data.passwordHash,
            role = data.role,
            isActive = true,
            emailNotify = true,
            failedLogins = 0,
            lockedUntil = null,
            position = "",
            mustChangePassword = data.mustChangePassword,
            tokenVersion = 0,
        )
        storage[id] = record
        return record
    }

    override fun update(id: Long, data: UpdateUserData): UserRecord? {
        val current = storage[id] ?: return null
        val updated = current.copy(
            fullName = data.fullName ?: current.fullName,
            role = data.role ?: current.role,
            isActive = data.isActive ?: current.isActive,
            passwordHash = data.passwordHash ?: current.passwordHash,
            emailNotify = data.emailNotify ?: current.emailNotify,
            position = data.position ?: current.position,
            mustChangePassword = data.mustChangePassword ?: current.mustChangePassword,
            tokenVersion = current.tokenVersion + if (data.incrementTokenVersion) 1 else 0,
        )
        storage[id] = updated
        return updated
    }

    override fun updateLoginFailure(id: Long, failedLogins: Int, lockedUntil: OffsetDateTime?) {
        val current = storage[id] ?: return
        storage[id] = current.copy(failedLogins = failedLogins, lockedUntil = lockedUntil)
    }

    override fun resetLoginFailures(id: Long) {
        val current = storage[id] ?: return
        storage[id] = current.copy(failedLogins = 0, lockedUntil = null)
    }
}
