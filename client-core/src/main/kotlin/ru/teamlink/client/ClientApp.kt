package ru.teamlink.client

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.model.Role

abstract class ClientApp(private val title: String, private val primary: Color) {
    protected abstract fun requiredRoles(): Set<Role>

    protected open fun workspace(api: ApiClient, session: ClientSession, logout: () -> Unit): Screen? = null

    @Composable
    private fun signedIn(api: DesktopApi, current: AuthState.SignedIn, logout: () -> Unit) {
        if (current.user.mustChangePassword) {
            profilePanel(api.profile, current.session, logout)
            return
        }
        val screen = remember(current) { workspace(api, current.session, logout) }
        val shared = remember(current) { SharedLayout(api, current.session, screen as? ProjectNavigator, logout) }
        shared.layout {
            if (screen == null) AccountPanel(title, current.user, logout) else screen.Content()
        }
    }

    fun run() {
        val testMode = System.getenv("TEAMLINK_AUTH_MOCK") == "true"
        val api: DesktopApi = if (testMode) TestApiClient() else KtorApiClient()
        api.use {
            val address = if (testMode) null else ServerAddress.forUser()
            val auth = AuthStore(api, requiredRoles(), address)
            application {
                val windowState = rememberWindowState(width = 960.dp, height = 720.dp)
                val tray = remember { MinimizedWindow(title) { windowState.isMinimized = false } }
                Window(
                    onCloseRequest = ::exitApplication,
                    title = title,
                    state = windowState,
                ) {
                    MaterialTheme(colorScheme = lightColorScheme(primary = primary, surface = Color.White)) {
                        val login = remember { LoginScreen(api, auth, title, testMode) }
                        val state by auth.status.collectAsState()
                        when (val current = state) {
                            is AuthState.SignedIn -> {
                                val minimized = tray.takeIf { windowState.isMinimized }
                                CompositionLocalProvider(localMinimizedWindow provides minimized) {
                                    signedIn(api, current, auth::logout)
                                }
                            }

                            else -> login.Content()
                        }
                    }
                }
            }
        }
    }
}

fun interface ProjectNavigator {
    fun openProject(project: ProjectDto)
}

abstract class Screen(protected val api: ApiClient) {
    @Composable
    @Suppress("FunctionNaming")
    abstract fun Content()
}
