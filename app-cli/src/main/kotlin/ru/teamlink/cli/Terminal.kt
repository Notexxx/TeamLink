package ru.teamlink.cli

import ru.teamlink.client.AdminFailure
import ru.teamlink.client.ChatFailure
import ru.teamlink.client.ClientSession
import ru.teamlink.client.DesktopApi
import ru.teamlink.client.ProjectFailure
import java.io.IOException
import java.nio.file.InvalidPathException

internal class EndOfInput : RuntimeException()
internal class SignOut : RuntimeException()
private class Back : RuntimeException()

internal class Terminal(
    private val read: (secret: Boolean) -> String?,
    private val write: (String) -> Unit,
) {
    fun say(text: String) {
        val line = buildString(text.length) {
            text.forEach { append(if (it.isISOControl()) ' ' else it) }
        }
        write(line)
    }

    fun ask(label: String, secret: Boolean = false): String {
        say("$label >")
        val line = read(secret) ?: throw EndOfInput()
        if (line.trim() in setOf("/назад", "/back")) throw Back()
        return if (secret) line else line.trim()
    }

    suspend fun attempt(action: suspend () -> Unit) {
        try {
            action()
        } catch (_: Back) {
            say("Действие отменено.")
        } catch (issue: IOException) {
            val expired = when (issue) {
                is ProjectFailure -> issue.expired
                is AdminFailure -> issue.expired
                is ChatFailure -> issue.expired
                else -> false
            }
            when (issue) {
                is ProjectFailure, is AdminFailure, is ChatFailure -> say(issue.message.orEmpty())
                else -> say("Не удалось выполнить операцию. Проверьте соединение или доступ к файлу.")
            }
            if (expired) throw SignOut()
        } catch (_: InvalidPathException) {
            say("Проверьте путь к файлу.")
        }
    }
}

internal fun systemTerminal(): Terminal {
    val console = System.console()
    val input = System.`in`.bufferedReader()
    fun read(secret: Boolean): String? = when {
        console == null -> input.readLine()

        !secret -> console.readLine()

        else -> console.readPassword()?.let { chars ->
            try {
                chars.concatToString()
            } finally {
                chars.fill('\u0000')
            }
        }
    }
    if (console == null) println("Ввод перенаправлен. Терминал может показывать пароль.")
    return Terminal(::read, ::println)
}

internal class Options {
    val actions = mutableListOf<Pair<String, suspend () -> Unit>>()

    fun option(label: String, action: suspend () -> Unit) {
        actions.add(label to action)
    }
}

internal class Workspace(
    val api: DesktopApi,
    val session: ClientSession,
    val demo: Boolean,
    private val terminal: Terminal,
) {
    val user get() = session.user

    fun say(text: String) = terminal.say(text)
    fun ask(label: String) = terminal.ask(label)
    fun secret(label: String) = terminal.ask(label, secret = true)
    fun logout(): Nothing = throw SignOut()

    fun value(label: String): String {
        var result = ask(label)
        while (result.isBlank()) result = ask("Заполните поле «$label» или введите /назад")
        return result
    }

    fun confirm(label: String) = ask("$label [да/Нет]").lowercase() in setOf("да", "д", "y", "yes")

    fun <T> choose(title: String, rows: List<T>, label: (T) -> String): T {
        say(title)
        if (rows.isEmpty()) throw ProjectFailure("Список пуст.")
        rows.forEachIndexed { index, item -> say("  ${index + 1}. ${label(item)}") }
        return rows[index(rows.size) ?: throw Back()]
    }

    suspend fun menu(title: String, build: suspend Options.() -> Unit) {
        while (true) {
            say("── $title ──")
            val options = Options().apply { build() }.actions
            options.forEachIndexed { i, action -> say("  ${i + 1}. ${action.first}") }
            val selected = index(options.size) ?: return
            terminal.attempt(options[selected].second)
        }
    }

    private fun index(size: Int): Int? {
        var number = ask("Выбор (0 — назад)").toIntOrNull()
        while (number == null || number !in 0..size) {
            number = ask("Введите номер от 0 до $size").toIntOrNull()
        }
        return if (number == 0) null else number - 1
    }
}
