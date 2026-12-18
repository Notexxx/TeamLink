package ru.teamlink.executor

import androidx.compose.ui.graphics.Color
import ru.teamlink.client.ApiClient
import ru.teamlink.client.ClientApp
import ru.teamlink.client.ClientSession
import ru.teamlink.client.Screen
import ru.teamlink.shared.model.Role

class ExecutorApp : ClientApp("TeamLink Workspace", Color(PRIMARY_COLOR)) {
    override fun requiredRoles(): Set<Role> = Role.entries.toSet()

    override fun workspace(api: ApiClient, session: ClientSession, logout: () -> Unit): Screen =
        MyProjectsScreen(api, session, logout)
}

private const val PRIMARY_COLOR = 0xFF167456
