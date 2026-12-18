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

    @Test
    fun `requireProjectOwner allows owner and ADMIN and rejects others`() {
        val admin = AuthenticatedUser(1L, "admin@teamlink.test", Role.ADMIN)
        val owner = AuthenticatedUser(2L, "owner@teamlink.test", Role.MANAGER)
        val otherManager = AuthenticatedUser(3L, "other@teamlink.test", Role.MANAGER)
        val executor = AuthenticatedUser(4L, "executor@teamlink.test", Role.EXECUTOR)

        assertDoesNotThrow { policy.requireProjectOwner(owner, ownerId = 2L) }
        assertDoesNotThrow { policy.requireProjectOwner(admin, ownerId = 2L) }
        assertThrows(ForbiddenException::class.java) { policy.requireProjectOwner(otherManager, ownerId = 2L) }
        assertThrows(ForbiddenException::class.java) { policy.requireProjectOwner(executor, ownerId = 2L) }
    }

    @Test
    fun `requireProjectMember allows ADMIN, owner, and active member only`() {
        val admin = AuthenticatedUser(1L, "admin@teamlink.test", Role.ADMIN)
        val owner = AuthenticatedUser(2L, "owner@teamlink.test", Role.MANAGER)
        val executor = AuthenticatedUser(4L, "executor@teamlink.test", Role.EXECUTOR)

        assertDoesNotThrow { policy.requireProjectMember(admin, ownerId = 2L, isActiveMember = false) }
        assertDoesNotThrow { policy.requireProjectMember(owner, ownerId = 2L, isActiveMember = false) }
        assertDoesNotThrow { policy.requireProjectMember(executor, ownerId = 2L, isActiveMember = true) }
        assertThrows(ForbiddenException::class.java) {
            policy.requireProjectMember(executor, ownerId = 2L, isActiveMember = false)
        }
    }
}
