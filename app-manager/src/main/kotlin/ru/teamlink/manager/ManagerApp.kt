package ru.teamlink.manager

import androidx.compose.ui.graphics.Color
import ru.teamlink.client.ApiClient
import ru.teamlink.client.ClientApp
import ru.teamlink.client.ClientSession
import ru.teamlink.client.Screen
import ru.teamlink.shared.model.Role

class ManagerApp : ClientApp("TeamLink Manager", Color(PRIMARY_COLOR)) {
    override fun requiredRoles(): Set<Role> = setOf(Role.MANAGER, Role.ADMIN)

    override fun workspace(api: ApiClient, session: ClientSession, logout: () -> Unit): Screen? =
        when (session.user.role) {
            Role.MANAGER -> ProjectsScreen(api, session, logout)
            Role.ADMIN -> AdminScreen(api, session, logout)
            Role.EXECUTOR -> null
        }
}

private const val PRIMARY_COLOR = 0xFF2456A6
