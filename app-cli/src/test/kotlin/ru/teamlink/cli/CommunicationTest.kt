package ru.teamlink.cli

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CommunicationTest {
    private val manager = "manager@teamlink.test"
    private val executor = "executor@teamlink.test"
    private val admin = "admin@teamlink.test"

    @Test
    fun `opening a chat from search marks the message as read for the sender`() {
        val message = "Проверь макет афиши"
        val output = script(
            manager, "test", "2", "1", "1", message, "0", "0",
            executor, "test", "4", "афиши", "1", "0", "0",
            manager, "test", "2", "1",
        )

        assertTrue("Сообщение отправлено." in output, output)
        assertTrue("] Менеджер — $message" in output, output)
        assertTrue("· прочитано] Вы — $message" in output, output)
    }

    @Test
    fun `reply all reaches the other recipient and includes the original sender`() {
        val output = script(
            manager, "test", "3", "3", "1", "да", "1", "нет",
            "Встреча", "Когда удобно?", "", "да", "0", "0",
            executor, "test", "3", "1", "1", "2", "В пятницу утром", "", "да", "0", "0", "0",
            admin, "test", "3", "1", "1",
        )

        assertTrue("Получатели — Исполнитель, Администратор" in output, output)
        assertTrue("Отправитель — Исполнитель" in output, output)
        assertTrue("Получатели — Администратор, Менеджер" in output, output)
        assertTrue("Re: Встреча · " in output, output)
        assertTrue("В пятницу утром" in output, output)
    }

    @Test
    fun `a mail notification opens the letter and allows downloading the selected attachment`(@TempDir dir: File) {
        val plan = File(dir, "план.txt").apply { writeText("План проекта") }
        val tasks = File(dir, "список задач.txt").apply { writeText("Задача 1\r\nЗадача 2") }
        val copy = File(dir, "копия.txt")
        val output = script(
            manager, "test", "3", "3", "1", "нет",
            "Документы", "К обсуждению", "$plan;$tasks", "да", "0", "0",
            executor, "test", "5", "1", "1", "3", "2", copy.path,
        )

        assertTrue("Вложение — ${plan.name}" in output, output)
        assertTrue("Вложение — ${tasks.name}" in output, output)
        assertTrue(copy.isFile, output)
        assertArrayEquals(tasks.readBytes(), copy.readBytes())
    }

    @Test
    fun `declining the confirmation leaves the sent folder empty`() {
        val output = script(
            manager, "test", "3", "3", "1", "нет",
            "Черновик", "Не отправлять", "", "нет", "2",
        )

        assertTrue("Отправить письмо?" in output, output)
        assertFalse("Письмо отправлено." in output, output)
        assertTrue("Список пуст." in output, output)
    }
}
