package ru.teamlink.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ProjectTest {
    private val manager = "manager@teamlink.test"
    private val executor = "executor@teamlink.test"

    @Test
    fun `a comment opens in context and download never replaces an existing file`(@TempDir dir: File) {
        val source = File(dir, "план.txt").apply { writeText("План") }
        val destination = File(dir, "копия.txt").apply { writeText("Исходный файл") }
        val output = script(
            executor, "test", "1", "1", "1", "1", "1",
            "1", "Проверьте протокол", source.path, "0", "0", "0", "0",
            manager, "test", "4", "протокол", "1", "3", "1", destination.path,
        )
        assertTrue("→ Исполнитель" in output, output)
        assertTrue("Такой файл уже существует" in output, output)
        assertEquals("Исходный файл", destination.readText())
    }

    @Test
    fun `archived projects are read only for an executor`() {
        val output = script(executor, "test", "1", "1", "3")
        assertTrue("Архив · только чтение" in output, output)
        assertFalse("Создать тему" in output)
        assertFalse("Восстановить" in output)
    }

    @Test
    fun `removing a member revokes access on the next login`() {
        val output = script(
            manager, "test", "1", "1", "1", "5", "2", "1", "да", "0", "0", "0", "0",
            executor, "test", "1", "1",
        )
        val projects = output.substringAfterLast("Мои проекты")
        assertTrue("Мобильное приложение" in projects, output)
        assertFalse("Сайт клиента" in projects, output)
    }
}
