package ru.teamlink.cli

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.client.teamLinkClient

internal fun script(vararg lines: String): String {
    val input = lines.iterator()
    val output = StringBuilder()
    val terminal = Terminal({ if (input.hasNext()) input.next() else null }) { output.appendLine(it) }
    teamLinkClient(demo = true).use { api -> runBlocking { terminal.runClient(api, null) } }
    return output.toString()
}

class SessionTest {
    private val manager = "manager@teamlink.test"
    private val executor = "executor@teamlink.test"
    private val admin = "admin@teamlink.test"

    @Test
    fun `invalid credentials never reach the workspace or echo secrets`() {
        val output = script(manager, "bad-password", "0")
        assertTrue("Неверный e-mail или пароль" in output, output)
        assertFalse("bad-password" in output)
        assertFalse("Проекты" in output)
    }

    @Test
    fun `executor can cancel a selection and cannot manage projects or accounts`() {
        val output = script(executor, "test", "99", "1", "1", "0", "0", "6")
        assertTrue("Введите номер от 0 до" in output, output)
        assertTrue("Мои проекты" in output, output)
        assertTrue("Изменить профиль" in output, output)
        assertFalse("Создать проект" in output)
        assertFalse("Администрирование" in output)
    }

    @Test
    fun `manager can cancel and then create a project`() {
        val output = script(
            manager, "test", "1", "2", "Отмена", "/назад",
            "2", "Кафедра", "Документы", "1",
        )
        assertFalse("Создан проект «Отмена»" in output)
        assertTrue("Создан проект «Кафедра»" in output, output)
        assertTrue("Кафедра · участников" in output, output)
    }

    @Test
    fun `temporary password gives no workspace access until changed`() {
        val email = "new@teamlink.test"
        val output = script(
            admin, "test", "7", "1", email, "Новый сотрудник", "3", "temp1234", "да", "0", "0",
            email, "temp1234", "/назад",
            email, "temp1234", "temp1234", "new12345", "да",
            email, "new12345",
        )
        assertTrue("Перед началом работы смените" in output, output)
        assertTrue("Пароль изменён" in output, output)
        val heading = "Новый сотрудник · Исполнитель"
        assertFalse(heading in output.substringBefore("Пароль изменён"), output)
        assertTrue(heading in output.substringAfter("Пароль изменён"), output)
        assertFalse("temp1234" in output || "new12345" in output)
    }
}
