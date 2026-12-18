package ru.teamlink.server.auth

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.shared.model.Role

class AccessPolicyTest {
    private val policy = AccessPolicy()

    @Test
    fun `requireAdmin allows ADMIN and rejects MANAGER and EXECUTOR`() {
        val admin = AuthenticatedUser(1L, "admin@teamlink.test", Role.ADMIN)
        val manager = AuthenticatedUser(2L, "manager@teamlink.test", Role.MANAGER)
        val executor = AuthenticatedUser(3L, "executor@teamlink.test", Role.EXECUTOR)

        assertDoesNotThrow { policy.requireAdmin(admin) }
        assertThrows(ForbiddenException::class.java) { policy.requireAdmin(manager) }
        assertThrows(ForbiddenException::class.java) { policy.requireAdmin(executor) }
    }

    @Test
    fun `requireManagerOrAdmin allows ADMIN and MANAGER and rejects EXECUTOR`() {
        val admin = AuthenticatedUser(1L, "admin@teamlink.test", Role.ADMIN)
        val manager = AuthenticatedUser(2L, "manager@teamlink.test", Role.MANAGER)
        val executor = AuthenticatedUser(3L, "executor@teamlink.test", Role.EXECUTOR)

        assertDoesNotThrow { policy.requireManagerOrAdmin(admin) }
        assertDoesNotThrow { policy.requireManagerOrAdmin(manager) }
        assertThrows(ForbiddenException::class.java) { policy.requireManagerOrAdmin(executor) }
    }

    @Test
    fun `canUseManagerClient returns true only for ADMIN and MANAGER`() {
        assertTrue(policy.canUseManagerClient(Role.ADMIN))
        assertTrue(policy.canUseManagerClient(Role.MANAGER))
        assertFalse(policy.canUseManagerClient(Role.EXECUTOR))
    }

    @Test
    fun `requireActiveAccount allows active user and rejects deactivated user`() {
        val activeUser = UserRecord(
            id = 1L,
            email = "active@teamlink.test",
            fullName = "Активный",
            passwordHash = "hash",
            role = Role.EXECUTOR,
            isActive = true,
            emailNotify = true,
            failedLogins = 0,
            lockedUntil = null,
        )
        val deactivatedUser = activeUser.copy(id = 2L, isActive = false)

        assertDoesNotThrow { policy.requireActiveAccount(activeUser) }
        assertThrows(ForbiddenException::class.java) { policy.requireActiveAccount(deactivatedUser) }
    }
}
