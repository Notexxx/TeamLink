package ru.teamlink.server.auth

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.db.tables.Users
import ru.teamlink.shared.model.Role
import java.time.OffsetDateTime

data class NewUserData(
    val email: String,
    val fullName: String,
    val passwordHash: String,
    val role: Role,
)

data class UpdateUserData(
    val fullName: String? = null,
    val role: Role? = null,
    val isActive: Boolean? = null,
    val passwordHash: String? = null,
    val emailNotify: Boolean? = null,
)

interface UserRepository {
    fun findById(id: Long): UserRecord?
    fun findByIds(ids: Set<Long>): List<UserRecord>
    fun findByEmail(email: String): UserRecord?
    fun findAll(): List<UserRecord>
    fun create(data: NewUserData): UserRecord
    fun update(id: Long, data: UpdateUserData): UserRecord?
    fun updateLoginFailure(id: Long, failedLogins: Int, lockedUntil: OffsetDateTime?)
    fun resetLoginFailures(id: Long)
}

class ExposedUserRepository : UserRepository {
    override fun findById(id: Long): UserRecord? = transaction {
        Users.selectAll()
            .where { Users.id eq id }
            .singleOrNull()
            ?.toUserRecord()
    }

    override fun findByIds(ids: Set<Long>): List<UserRecord> {
        if (ids.isEmpty()) return emptyList()
        return transaction {
            Users.selectAll()
                .where { Users.id inList ids }
                .orderBy(Users.id to SortOrder.ASC)
                .map { it.toUserRecord() }
        }
    }

    override fun findByEmail(email: String): UserRecord? = transaction {
        Users.selectAll()
            .where { Users.email eq email }
            .singleOrNull()
            ?.toUserRecord()
    }

    override fun findAll(): List<UserRecord> = transaction {
        Users.selectAll()
            .orderBy(Users.id to SortOrder.ASC)
            .map { it.toUserRecord() }
    }

    override fun create(data: NewUserData): UserRecord = transaction {
        val id = Users.insertAndGetId {
            it[email] = data.email
            it[fullName] = data.fullName
            it[passwordHash] = data.passwordHash
            it[role] = data.role
        }.value

        Users.selectAll()
            .where { Users.id eq id }
            .single()
            .toUserRecord()
    }

    override fun update(id: Long, data: UpdateUserData): UserRecord? = transaction {
        val hasChanges = listOf(
            data.fullName,
            data.role,
            data.isActive,
            data.passwordHash,
            data.emailNotify,
        ).any { it != null }

        if (!hasChanges) {
            return@transaction Users.selectAll()
                .where { Users.id eq id }
                .singleOrNull()
                ?.toUserRecord()
        }

        val updated = Users.update({ Users.id eq id }) { statement ->
            data.fullName?.let { statement[fullName] = it }
            data.role?.let { statement[role] = it }
            data.isActive?.let { statement[isActive] = it }
            data.passwordHash?.let { statement[passwordHash] = it }
            data.emailNotify?.let { statement[emailNotify] = it }
        }
        if (updated == 0) {
            null
        } else {
            Users.selectAll()
                .where { Users.id eq id }
                .singleOrNull()
                ?.toUserRecord()
        }
    }

    override fun updateLoginFailure(id: Long, failedLogins: Int, lockedUntil: OffsetDateTime?) {
        transaction {
            Users.update({ Users.id eq id }) {
                it[Users.failedLogins] = failedLogins
                it[Users.lockedUntil] = lockedUntil
            }
        }
    }

    override fun resetLoginFailures(id: Long) {
        transaction {
            Users.update({ Users.id eq id }) {
                it[Users.failedLogins] = 0
                it[Users.lockedUntil] = null
            }
        }
    }

    private fun ResultRow.toUserRecord(): UserRecord = UserRecord(
        id = this[Users.id].value,
        email = this[Users.email],
        fullName = this[Users.fullName],
        passwordHash = this[Users.passwordHash],
        role = this[Users.role],
        isActive = this[Users.isActive],
        emailNotify = this[Users.emailNotify],
        failedLogins = this[Users.failedLogins],
        lockedUntil = this[Users.lockedUntil],
    )
}
