package ru.teamlink.executor

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.client.ProjectFailure
import ru.teamlink.shared.dto.ProjectDto
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
class MyProjectsScreenTest {
    private val site = ProjectDto(1, 1, "Сайт", "Дизайн", false, 2, 1, unreadCommentCount = 2)
    private val app = ProjectDto(2, 1, "Приложение", "Разработка", false, 1, 0)

    @Test
    fun `search and archive only show matching projects without management actions`() = SwingUtilities.invokeAndWait {
        val archive = app.copy(isArchived = true)
        View { listOf(site, archive) }.use { view ->
            assertTrue(view.shows("Новых комментариев · 2"))
            assertFalse(view.shows("+  Новый проект"))
            assertFalse(view.shows("Редактировать"))
            view.search(" приЛО ")
            assertTrue(view.shows("По этому названию ничего не найдено."))
            view.click("Архив · 1")
            assertTrue(view.shows("Разработка"))
            assertTrue(view.shows("АРХИВ · ТОЛЬКО ЧТЕНИЕ"))
            assertFalse(view.shows("Новых комментариев · 0"))
            assertFalse(view.shows("Восстановить"))
        }
    }

    @Test
    fun `refresh removes revoked data and retry only signs out on expiry`() = SwingUtilities.invokeAndWait {
        var response: () -> List<ProjectDto> = { listOf(site, app) }
        View { response() }.use { view ->
            view.click("Приложение")
            assertTrue(view.shows("Разработка"))
            response = { listOf(site) }
            view.click("Обновить")
            assertFalse(view.shows("Разработка"))
            assertTrue(view.shows("Дизайн"))
            response = { throw ProjectFailure("Нет доступа") }
            view.click("Обновить")
            assertTrue(view.shows("Нет доступа"))
            assertFalse(view.shows("Дизайн"))
            assertFalse(view.signedOut)
            response = { throw java.io.IOException() }
            view.click("Повторить")
            assertTrue(view.shows("Не удалось загрузить проекты. Проверьте подключение."))
            response = { emptyList() }
            view.click("Повторить")
            assertTrue(view.shows("Вы пока не участвуете в проектах."))
            response = { throw ProjectFailure("Войдите заново.", expired = true) }
            view.click("Обновить")
            assertTrue(view.signedOut)
        }
    }

    private class View(load: suspend () -> List<ProjectDto>) : AutoCloseable {
        var signedOut = false
        private val scene = ImageComposeScene(WIDTH, HEIGHT) {
            MaterialTheme { myProjects("Исполнитель", { signedOut = true }, load = load) }
        }
        private var time = System.nanoTime()

        init {
            render()
        }

        fun shows(label: String) = find(label) != null

        fun click(label: String) {
            check(find(label)?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) { label }
            render()
        }

        fun search(text: String) {
            val edit = nodes().mapNotNull { it.config.getOrNull(SemanticsActions.SetText)?.action }.single()
            check(edit(AnnotatedString(text)))
            render()
        }

        private fun find(label: String) = nodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
        }

        private fun nodes() = scene.semanticsOwners.flatMap { descendants(it.rootSemanticsNode) }

        private fun descendants(node: SemanticsNode): List<SemanticsNode> = listOf(node) +
            node.children.flatMap(::descendants)

        private fun render() {
            repeat(FRAMES) {
                time += FRAME_NANOS
                scene.render(time).close()
            }
        }

        override fun close() = scene.close()
    }

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 720
        const val FRAMES = 10
        const val FRAME_NANOS = 25_000_000L
    }
}
