package ru.teamlink.client

import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.dto.error
import ru.teamlink.shared.model.Role
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

// Данные для TEAMLINK_AUTH_MOCK. Не записываем пароли и токены на диск.
internal class TestDirectory(initial: Map<String, CurrentUser>) {
    private val users = initial.map { (email, u) ->
        UserDto(u.id, email, u.fullName, u.role, isActive = true, emailNotify = u.emailNotify)
    }.associateBy { it.id }.toMutableMap()
    private val passwords = initial.values.associate { it.id to "test" }.toMutableMap()
    private val sessions = initial.mapValues { it.value.id }.toMutableMap()
    private val attempts = mutableMapOf<Long, Int>()
    private val temporary = initial.values.filter { it.mustChangePassword }.map { it.id }.toMutableSet()
    private val positions = initial.values.associate { it.id to it.position }.toMutableMap()

    fun canWork(session: ClientSession): Boolean =
        !session.user.mustChangePassword && get(session.token) == session.user

    fun contacts() = users.values.filter { it.isActive }.map {
        Contact(it.id, it.fullName, it.email, it.id in sessions.values)
    }

    operator fun get(token: String): CurrentUser? {
        val user = users[sessions[token]] ?: return null
        return CurrentUser(
            user.id,
            user.fullName,
            user.role,
            positions[user.id].orEmpty(),
            user.emailNotify,
            user.id in temporary,
        ).takeIf { user.isActive }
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

    private fun checkPassword(user: UserDto, password: String) {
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

    val profile = object : ProfileApi {
        private fun verify(session: ClientSession): Long {
            if (get(session.token) != session.user) throw ProjectFailure("Войдите заново.", expired = true)
            return session.user.id
        }

        override suspend fun update(session: ClientSession, request: ProfileChange) {
            val id = verify(session)
            if (id in temporary) throw ProjectFailure("Сначала смените временный пароль.")
            request.error()?.let { throw ProjectFailure(it) }
            positions[id] = request.position.trim()
            users[id] = users.getValue(id).copy(fullName = request.fullName.trim(), emailNotify = request.emailNotify)
        }

        override suspend fun password(session: ClientSession, request: PasswordChange) {
            val id = verify(session)
            request.error()?.let { throw ProjectFailure(it) }
            if (passwords[id] != request.previous) throw ProjectFailure("Проверьте текущий пароль.")
            passwords[id] = request.replacement
            temporary.remove(id)
            sessions.entries.removeIf { it.value == id }
        }
    }

    fun admin(session: ClientSession, projects: TestProjects): AdminApi = object : AdminApi {
        private fun verify() {
            if (!canWork(session) || session.user.role != Role.ADMIN) {
                throw AdminFailure("Требуются права администратора.", expired = true)
            }
        }

        override suspend fun projects(): List<ProjectDto> {
            verify()
            return projects.list()
        }

        override suspend fun transfer(id: Long, ownerId: Long) {
            verify()
            val user = users[ownerId]
            if (user?.role != Role.MANAGER || !user.isActive) throw AdminFailure("Выберите активного менеджера.")
            projects.transfer(id, ownerId)
        }

        override suspend fun users(): List<UserDto> {
            verify()
            return users.values.toList()
        }

        override suspend fun create(request: CreateUserRequest): UserDto {
            verify()
            request.error()?.let { throw AdminFailure(it) }
            val email = request.email.trim().lowercase()
            if (users.values.any { it.email == email }) throw AdminFailure("E-mail уже занят.")
            val id = users.keys.max() + 1
            val user = UserDto(id, email, request.fullName.trim(), request.role, isActive = true, emailNotify = true)
            users[id] = user
            passwords[id] = request.password
            temporary.add(id)
            return user
        }

        override suspend fun change(id: Long, change: UpdateUserRequest): UserDto {
            verify()
            change.error(id == session.user.id)?.let { throw AdminFailure(it) }
            if (change.role != null && change.role != Role.MANAGER && projects.list().any { it.ownerId == id }) {
                throw AdminFailure("Сначала передайте проекты другому менеджеру.")
            }
            return update(id, change)
        }
    }

    private fun update(id: Long, change: UpdateUserRequest): UserDto {
        val user = users[id] ?: throw AdminFailure("Сотрудник не найден.")
        val updated = user.copy(
            fullName = change.fullName?.trim() ?: user.fullName,
            emailNotify = change.emailNotify ?: user.emailNotify,
            role = change.role ?: user.role,
            isActive = change.isActive ?: user.isActive,
            lockedUntil = user.lockedUntil.takeUnless { change.unlock == true },
        )
        change.password?.let {
            passwords[id] = it
            temporary.add(id)
            sessions.entries.removeIf { entry -> entry.value == id }
        }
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
