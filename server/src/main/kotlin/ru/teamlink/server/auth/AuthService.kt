package ru.teamlink.server.auth

import ru.teamlink.server.common.AccountLockedException
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.UnauthorizedException
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import java.time.Clock
import java.time.OffsetDateTime

/**
 * Бизнес-логика авторизации, профиля и смены пароля (ТП-09, СТ-03, СТ-08).
 */
class AuthService(
    private val userRepository: UserRepository,
    private val passwordHasher: PasswordHasher,
    private val jwtService: JwtService,
    private val accessPolicy: AccessPolicy,
    private val clock: Clock = Clock.systemUTC(),
    private val onSessionRevoked: (Long) -> Unit = {},
) {
    fun login(request: LoginRequest): LoginResponse {
        val email = request.email.trim().lowercase()
        val user = userRepository.findByEmail(email) ?: throw UnauthorizedException()

        accessPolicy.requireActiveAccount(user)

        val now = OffsetDateTime.now(clock)
        if (user.lockedUntil != null && user.lockedUntil.isAfter(now)) {
            throw AccountLockedException()
        }

        if (passwordHasher.verify(password = request.password, hash = user.passwordHash)) {
            userRepository.resetLoginFailures(user.id)
            val token = jwtService.generateToken(
                user = AuthenticatedUser(user.id, user.email, user.role),
                tokenVersion = user.tokenVersion,
            )
            return LoginResponse(token)
        } else {
            recordFailedLogin(user, now)
        }
    }

    /**
     * Возвращает профиль текущего авторизованного пользователя (`GET /api/v1/users/me`).
     */
    fun getCurrentUser(actor: AuthenticatedUser): CurrentUser =
        requireActiveUser(actor.id).toCurrentUser()

    /**
     * Обновляет ФИО, должность и флаг e-mail уведомлений текущего пользователя (`PATCH /api/v1/users/me`).
     */
    fun updateProfile(actor: AuthenticatedUser, request: ProfileChange) {
        request.error()?.let { throw BadRequestException(it) }
        val user = requireActiveUser(actor.id)
        if (user.mustChangePassword) {
            throw ForbiddenException("Сначала измените временный пароль.")
        }
        userRepository.update(
            id = user.id,
            data = UpdateUserData(
                fullName = request.fullName.trim(),
                position = request.position.trim(),
                emailNotify = request.emailNotify,
            ),
        )
    }

    /**
     * Меняет пароль текущего пользователя, снимает флаг временного пароля и отзывает старые токены
     * (`PATCH /api/v1/users/me/password`).
     */
    fun changePassword(actor: AuthenticatedUser, request: PasswordChange) {
        request.error()?.let { throw BadRequestException(it) }
        val user = requireActiveUser(actor.id)
        if (!passwordHasher.verify(request.previous, user.passwordHash)) {
            throw BadRequestException("Неверный текущий пароль.")
        }
        userRepository.update(
            id = user.id,
            data = UpdateUserData(
                passwordHash = passwordHasher.hash(request.replacement),
                mustChangePassword = false,
                incrementTokenVersion = true,
            ),
        )
        onSessionRevoked(user.id)
    }

    private fun requireActiveUser(userId: Long): UserRecord {
        val user = userRepository.findById(userId) ?: throw UnauthorizedException()
        accessPolicy.requireActiveAccount(user)
        return user
    }

    private fun recordFailedLogin(user: UserRecord, now: OffsetDateTime): Nothing {
        val count = if (user.lockedUntil != null && !user.lockedUntil.isAfter(now)) 0 else user.failedLogins
        val newFailedLogins = count + 1
        val lockUntil = if (newFailedLogins >= MAX_FAILED_LOGINS) {
            now.plusMinutes(LOCK_DURATION_MINUTES)
        } else {
            null
        }
        userRepository.updateLoginFailure(user.id, newFailedLogins, lockUntil)
        throw UnauthorizedException()
    }

    companion object {
        const val MAX_FAILED_LOGINS = 5
        const val LOCK_DURATION_MINUTES = 15L
    }
}
