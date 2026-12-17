package ru.teamlink.client

import ru.teamlink.shared.dto.Account
import ru.teamlink.shared.dto.AccountChange
import ru.teamlink.shared.dto.AccountCreated
import ru.teamlink.shared.dto.CreateAccount
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.model.Role
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

// Данные для TEAMLINK_AUTH_MOCK. Не записываем пароли и токены на диск.
internal class TestDirectory(initial: Map<String, CurrentUser>) {
    private val users = initial.map { (email, u) -> Account(u.id, u.fullName, email, u.role, true) }
        .associateBy { it.id }.toMutableMap()
    private val passwords = initial.values.associate { it.id to "test" }.toMutableMap()
    private val sessions = initial.mapValues { it.value.id }.toMutableMap()
    private val attempts = mutableMapOf<Long, Int>()

    operator fun get(token: String): CurrentUser? {
        val user = users[sessions[token]] ?: return null
        return CurrentUser(user.id, user.fullName, user.role).takeIf { user.isActive }
    }

    fun login(request: LoginRequest): LoginResponse {
        val user = users.values.find { it.email.equals(request.email, true) && it.isActive }
            ?: throw LoginFailure(INVALID_LOGIN)
        if (user.lockedUntil?.let { it > Clock.System.now() } == true) {
            throw LoginFailure("Повторите через 15 минут.")
        }
        checkPassword(user, request.password)
        attempts.remove(user.id)
        users[user.id] = user.copy(lockedUntil = null)
        val token = UUID.randomUUID().toString()
        sessions[token] = user.id
        return LoginResponse(token)
    }

    private fun checkPassword(user: Account, password: String) {
        if (password == passwords[user.id]) return
        val failures = attempts.getOrDefault(user.id, 0) + 1
        if (failures >= MAX_ATTEMPTS) {
            attempts.remove(user.id)
            users[user.id] = user.copy(lockedUntil = Clock.System.now() + LOCK_TIME)
        } else {
            attempts[user.id] = failures
        }
        throw LoginFailure(INVALID_LOGIN)
    }

    fun admin(session: ClientSession, projects: ProjectApi): AdminApi = object : AdminApi {
        private fun verify() {
            if (get(session.token) != session.user || session.user.role != Role.ADMIN) {
                throw AdminFailure("Требуются права администратора.", expired = true)
            }
        }

        override suspend fun users(): List<Account> {
            verify()
            return users.values.toList()
        }

        override suspend fun create(request: CreateAccount): AccountCreated {
            verify()
            request.error()?.let { throw AdminFailure(it) }
            if (users.values.any { it.email.equals(request.email, true) }) throw AdminFailure("E-mail уже занят.")
            val id = users.keys.max() + 1
            val user = Account(id, request.fullName.trim(), request.email, request.role, true)
            val password = UUID.randomUUID().toString()
            users[id] = user
            passwords[id] = password
            return AccountCreated(user, password)
        }

        override suspend fun change(id: Long, change: AccountChange): Account {
            verify()
            change.error(id == session.user.id)?.let { throw AdminFailure(it) }
            if (change.role != null && change.role != Role.MANAGER && projects.list().any { it.ownerId == id }) {
                throw AdminFailure("Сначала передайте проекты другому менеджеру.")
            }
            return update(id, change)
        }
    }

    private fun update(id: Long, change: AccountChange): Account {
        val user = users[id] ?: throw AdminFailure("Сотрудник не найден.")
        val updated = user.copy(
            role = change.role ?: user.role,
            isActive = change.isActive ?: user.isActive,
            lockedUntil = user.lockedUntil.takeUnless { change.unlock == true },
        )
        if (change.unlock == true) attempts.remove(id)
        if (!updated.isActive || updated.role != user.role) sessions.entries.removeIf { it.value == id }
        users[id] = updated
        return updated
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
        val LOCK_TIME = 15.minutes
    }
}
