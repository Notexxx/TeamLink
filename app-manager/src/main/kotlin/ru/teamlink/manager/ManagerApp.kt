package ru.teamlink.manager

import androidx.compose.ui.graphics.Color
import ru.teamlink.client.ClientApp
import ru.teamlink.shared.model.Role

class ManagerApp : ClientApp("TeamLink Manager", Color(PRIMARY_COLOR)) {
    override fun requiredRoles(): Set<Role> = setOf(Role.MANAGER, Role.ADMIN)
}

private const val PRIMARY_COLOR = 0xFF2456A6
