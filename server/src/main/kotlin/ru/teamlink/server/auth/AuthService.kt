package ru.teamlink.server.auth

import ru.teamlink.server.common.AccountLockedException
import ru.teamlink.server.common.UnauthorizedException
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.dto.LoginResponse
import java.time.Clock
import java.time.OffsetDateTime

/**
 * Бизнес-логика авторизации (ТП-09, СТ-03, СТ-08).
 */
class AuthService(
    private val userRepository: UserRepository,
    private val passwordHasher: PasswordHasher,
    private val jwtService: JwtService,
    private val accessPolicy: AccessPolicy,
    private val clock: Clock = Clock.systemUTC(),
) {
    /**
     * Выполняет вход пользователя по e-mail и паролю и выдаёт JWT-токен.
     *
     * Алгоритм по шагам:
     * 1. Нормализуй e-mail: `request.email.trim().lowercase()`.
     * 2. Найди пользователя через `userRepository.findByEmail(email)`.
     *    Если не найден — брось `UnauthorizedException()` (СТ-08: не раскрываем, есть ли такой e-mail).
     * 3. Проверь активность учётной записи через `accessPolicy.requireActiveAccount(user)`.
     * 4. Проверь временную блокировку (СТ-08): получи текущее время `val now = OffsetDateTime.now(clock)`.
     *    Если `user.lockedUntil != null && user.lockedUntil.isAfter(now)` — брось `AccountLockedException()`.
     * 5. Проверь пароль через `passwordHasher.verify(request.password, user.passwordHash)`.
     *    Если пароль НЕ подошёл:
     *    - если старая блокировка уже истекла (`user.lockedUntil != null && !user.lockedUntil.isAfter(now)`),
     *      начинай отсчёт с 0, иначе с `user.failedLogins`;
     *    - увеличь счётчик на 1 (`newFailedLogins`);
     *    - если `newFailedLogins >= MAX_FAILED_LOGINS`, вычисли `now.plusMinutes(LOCK_DURATION_MINUTES)`,
     *      иначе `null`;
     *    - сохрани в БД: `userRepository.updateLoginFailure(user.id, newFailedLogins, lockUntil)`;
     *    - брось `UnauthorizedException()`.
     * 6. Если пароль подошёл:
     *    - сбрось счётчик неудач: `userRepository.resetLoginFailures(user.id)`;
     *    - сгенерируй токен: `jwtService.generateToken(AuthenticatedUser(user.id, user.email, user.role))`;
     *    - верни `LoginResponse(token = token)`.
     */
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
            val token = jwtService.generateToken(AuthenticatedUser(user.id, user.email, user.role))
            return LoginResponse(token)
        } else {
            recordFailedLogin(user, now)
        }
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

    /**
     * Возвращает профиль текущего авторизованного пользователя (`GET /api/v1/users/me`).
     */
    fun getCurrentUser(actor: AuthenticatedUser): CurrentUser {
        val user = userRepository.findById(actor.id) ?: throw UnauthorizedException()
        accessPolicy.requireActiveAccount(user)
        return user.toCurrentUser()
    }

    companion object {
        const val MAX_FAILED_LOGINS = 5
        const val LOCK_DURATION_MINUTES = 15L
    }
}
