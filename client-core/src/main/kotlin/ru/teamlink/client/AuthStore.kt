package ru.teamlink.client

import io.ktor.client.call.NoTransformationFoundException
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.LoginRequest
import ru.teamlink.shared.model.Role
import java.io.IOException

class ClientSession internal constructor(val user: CurrentUser, internal val server: String, internal val token: String)

fun teamLinkClient(demo: Boolean): DesktopApi = if (demo) TestApiClient() else KtorApiClient()

suspend fun ApiClient.signIn(server: String, email: String, password: String): ClientSession {
    val auth = AuthStore(this, Role.entries.toSet())
    auth.login(server, email, password)
    return when (val state = auth.status.value) {
        is AuthState.SignedIn -> state.session
        is AuthState.SignedOut -> throw LoginFailure(state.error ?: INVALID_LOGIN)
        is AuthState.SigningIn -> error("Вход не завершён.")
    }
}

internal sealed interface AuthState {
    data class SignedOut(val error: String? = null) : AuthState
    class SigningIn : AuthState
    class SignedIn(val user: CurrentUser, server: String, token: String) : AuthState {
        val session = ClientSession(user, server, token)
    }
}

internal class AuthStore(
    private val api: ApiClient,
    private val roles: Set<Role>,
    private val address: ServerAddress? = null,
) {
    val initialServer = address?.read() ?: DEFAULT_SERVER
    private val state = MutableStateFlow<AuthState>(AuthState.SignedOut())
    val status = state.asStateFlow()

    suspend fun login(server: String, email: String, password: String) {
        val previous = state.value
        val attempt = AuthState.SigningIn()
        if (previous !is AuthState.SignedOut || !state.compareAndSet(previous, attempt)) return
        try {
            val result = authenticate(server.trim(), LoginRequest(email.trim(), password))
            if (state.compareAndSet(attempt, result) && result is AuthState.SignedIn) {
                address?.save(result.session.server)
            }
        } finally {
            state.compareAndSet(attempt, AuthState.SignedOut())
        }
    }

    private suspend fun authenticate(server: String, request: LoginRequest): AuthState = try {
        val token = api.login(server, request).token
        if (token.isBlank() || token.any { it.isISOControl() }) throw LoginFailure(INVALID_RESPONSE)
        val user = api.currentUser(server, token)
        if (user.role in roles) {
            AuthState.SignedIn(user, server, token)
        } else {
            AuthState.SignedOut("Для этой учётной записи откройте TeamLink Workspace.")
        }
    } catch (failure: LoginFailure) {
        AuthState.SignedOut(failure.reason)
    } catch (_: IOException) {
        AuthState.SignedOut("Не удалось связаться с сервером. Проверьте адрес и подключение.")
    } catch (_: ContentConvertException) {
        AuthState.SignedOut(INVALID_RESPONSE)
    } catch (_: NoTransformationFoundException) {
        AuthState.SignedOut(INVALID_RESPONSE)
    } catch (_: SerializationException) {
        AuthState.SignedOut(INVALID_RESPONSE)
    }

    fun logout() {
        state.value = AuthState.SignedOut()
    }

    private companion object {
        const val INVALID_RESPONSE = "Сервер вернул некорректный ответ."
    }
}
