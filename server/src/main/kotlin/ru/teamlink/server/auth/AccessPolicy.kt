package ru.teamlink.server.auth

import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.shared.model.Role

/**
 * Политика доступа (СТ-04): проверяет роли и статус учётной записи на сервере.
 */
class AccessPolicy {
    /**
     * Проверяет, что действие выполняет администратор.
     * Если роль не Role.ADMIN — бросает ForbiddenException.
     */
    fun requireAdmin(actor: AuthenticatedUser) {
        if (actor.role != Role.ADMIN) {
            throw ForbiddenException("Требуются права администратора.")
        }
    }

    /**
     * Проверяет, что действие выполняет менеджер или администратор.
     * Если роль Role.EXECUTOR — бросает ForbiddenException.
     */
    fun requireManagerOrAdmin(actor: AuthenticatedUser) {
        if (!canUseManagerClient(actor.role)) {
            throw ForbiddenException("Требуются права администратора или менеджера.")
        }
    }

    /**
     * Можно ли пользователю с этой ролью входить в клиент менеджера (TeamLink Manager).
     * По спецификации — только Role.ADMIN и Role.MANAGER.
     */
    fun canUseManagerClient(role: Role): Boolean = when (role) {
        Role.ADMIN -> true
        Role.MANAGER -> true
        Role.EXECUTOR -> false
    }

    /**
     * Проверяет, что учётная запись не деактивирована администратором (isActive == true).
     * Если !user.isActive — бросает ForbiddenException.
     */
    fun requireActiveAccount(user: UserRecord) {
        if (!user.isActive) {
            throw ForbiddenException("Учетная запись деактивирована.")
        }
    }
}
