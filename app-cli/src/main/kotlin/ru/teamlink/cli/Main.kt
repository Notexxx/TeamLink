package ru.teamlink.cli

import kotlinx.coroutines.runBlocking
import ru.teamlink.client.DEFAULT_SERVER
import ru.teamlink.client.DesktopApi
import ru.teamlink.client.serverOrigin
import ru.teamlink.client.signIn
import ru.teamlink.client.teamLinkClient
import java.io.IOException

private const val USAGE = "TeamLink CLI [--demo | --server URL | --help]"

fun main(args: Array<String>) {
    val mock = System.getenv("TEAMLINK_AUTH_MOCK") == "true"
    val server = when {
        args.isEmpty() -> if (mock) null else DEFAULT_SERVER

        args.contentEquals(arrayOf("--demo")) -> null

        args.size == 2 && args.first() == "--server" -> serverOrigin(args.last()) ?: run {
            println("Проверьте адрес. Используйте HTTPS или локальный HTTP без пути, имени пользователя и пароля.")
            return
        }

        else -> {
            println(USAGE)
            println("По умолчанию $DEFAULT_SERVER. Для входа без сервера укажите --demo.")
            return
        }
    }
    teamLinkClient(demo = server == null).use { api ->
        runBlocking { systemTerminal().runClient(api, server) }
    }
}

internal suspend fun Terminal.runClient(api: DesktopApi, server: String?) {
    say("TeamLink CLI · ${server ?: "Демонстрационный режим"}")
    say("0 — назад, в главном меню — выйти из аккаунта. /назад — отменить ввод.")
    if (server == null) {
        say("manager@teamlink.test, executor@teamlink.test или admin@teamlink.test · пароль test")
        say("Данные сохраняются только до закрытия программы.")
    }
    try {
        while (true) {
            try {
                attempt { login(api, server) }
            } catch (_: SignOut) {
                say("Сеанс завершён.")
            }
        }
    } catch (_: EndOfInput) {
        say("До встречи!")
    }
}

private suspend fun Terminal.login(api: DesktopApi, server: String?) {
    val email = ask("E-mail (0 — завершить программу)")
    if (email == "0") throw EndOfInput()
    if (email.isBlank()) return
    val password = ask("Пароль", secret = true)
    val session = try {
        api.signIn(server ?: DEFAULT_SERVER, email, password)
    } catch (issue: IOException) {
        say(issue.message ?: "Не удалось войти.")
        return
    }
    val workspace = Workspace(api, session, server == null, this)
    if (session.user.mustChangePassword) {
        say("Перед началом работы смените временный пароль.")
        workspace.changePassword()
    } else {
        workspace.home()
    }
}
