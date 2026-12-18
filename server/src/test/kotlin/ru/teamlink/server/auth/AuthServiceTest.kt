package ru.teamlink.server.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import ru.teamlink.server.common.AccountLockedException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.UnauthorizedException
import ru.teamlink.server.config.JwtConfig
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.model.Role
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class AuthServiceTest {
    private lateinit var repository: InMemoryUserRepository
    private lateinit var passwordHasher: PasswordHasher
    private lateinit var clock: MutableClock
    private lateinit var jwtService: JwtService
    private lateinit var authService: AuthService

    @BeforeEach
    fun setUp() {
        repository = InMemoryUserRepository()
        passwordHasher = BcryptPasswordHasher(cost = TEST_BCRYPT_COST)
        clock = MutableClock(Instant.parse("2026-12-17T10:00:00Z"))
        jwtService = JwtService(JwtConfig(), clock)
        authService = AuthService(
            userRepository = repository,
            passwordHasher = passwordHasher,
            jwtService = jwtService,
            accessPolicy = AccessPolicy(),
            clock = clock,
        )

        repository.create(
            NewUserData(
                email = "manager@teamlink.test",
                fullName = "Руководитель Проектов",
                passwordHash = passwordHasher.hash("secret123"),
                role = Role.MANAGER,
            ),
        )
    }

    @Test
    fun `login succeeds with valid credentials and normalizes email`() {
        val response = authService.login(LoginRequest("  Manager@TeamLink.Test  ", "secret123"))

        assertTrue(response.token.isNotBlank())
        val decoded = jwtService.buildVerifier().verify(response.token)
        assertEquals("1", decoded.subject)
        assertEquals("MANAGER", decoded.getClaim("role").asString())
    }

    @Test
    fun `login returns same UnauthorizedException for unknown email and wrong password`() {
        val unknownError = assertThrows(UnauthorizedException::class.java) {
            authService.login(LoginRequest("missing@teamlink.test", "secret123"))
        }
        val wrongPasswordError = assertThrows(UnauthorizedException::class.java) {
            authService.login(LoginRequest("manager@teamlink.test", "wrong"))
        }

        assertEquals(unknownError.message, wrongPasswordError.message)
    }

    @Test
    fun `login resets failed attempts after successful login`() {
        repeat(2) {
            assertThrows(UnauthorizedException::class.java) {
                authService.login(LoginRequest("manager@teamlink.test", "wrong"))
            }
        }
        assertEquals(2, repository.findByEmail("manager@teamlink.test")?.failedLogins)

        authService.login(LoginRequest("manager@teamlink.test", "secret123"))

        val user = repository.findByEmail("manager@teamlink.test")
        assertEquals(0, user?.failedLogins)
        assertNull(user?.lockedUntil)
    }

    @Test
    fun `login locks account for 15 minutes after 5 failed attempts and unlocks later`() {
        repeat(AuthService.MAX_FAILED_LOGINS) {
            assertThrows(UnauthorizedException::class.java) {
                authService.login(LoginRequest("manager@teamlink.test", "wrong"))
            }
        }

        // 6-я попытка блокируется даже при правильном пароле (СТ-08)
        assertThrows(AccountLockedException::class.java) {
            authService.login(LoginRequest("manager@teamlink.test", "secret123"))
        }

        // Перематываем время на 16 минут вперёд — блокировка истекла
        clock.advance(Duration.ofMinutes(UNLOCK_ADVANCE_MINUTES))

        // После истечения 15 минут одиночная ошибка не должна сразу снова блокировать
        assertThrows(UnauthorizedException::class.java) {
            authService.login(LoginRequest("manager@teamlink.test", "wrong"))
        }
        assertEquals(1, repository.findByEmail("manager@teamlink.test")?.failedLogins)

        val response = authService.login(LoginRequest("manager@teamlink.test", "secret123"))
        assertTrue(response.token.isNotBlank())
        assertEquals(0, repository.findByEmail("manager@teamlink.test")?.failedLogins)
    }

    @Test
    fun `login rejects deactivated user`() {
        val deactivated = repository.create(
            NewUserData(
                email = "blocked@teamlink.test",
                fullName = "Заблокированный",
                passwordHash = passwordHasher.hash("secret123"),
                role = Role.EXECUTOR,
            ),
        )
        repository.update(deactivated.id, UpdateUserData(isActive = false))

        assertThrows(ForbiddenException::class.java) {
            authService.login(LoginRequest("blocked@teamlink.test", "secret123"))
        }
    }

    @Test
    fun `getCurrentUser returns profile of active user`() {
        val actor = AuthenticatedUser(1L, "manager@teamlink.test", Role.MANAGER)

        val current = authService.getCurrentUser(actor)

        assertEquals(1L, current.id)
        assertEquals("Руководитель Проектов", current.fullName)
        assertEquals(Role.MANAGER, current.role)
    }

    private class MutableClock(
        private var current: Instant,
        private val zoneId: ZoneId = ZoneOffset.UTC,
    ) : Clock() {
        fun advance(duration: Duration) {
            current = current.plus(duration)
        }

        override fun getZone(): ZoneId = zoneId

        override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone)

        override fun instant(): Instant = current
    }

    private companion object {
        const val TEST_BCRYPT_COST = 4
        const val UNLOCK_ADVANCE_MINUTES = 16L
    }
}
