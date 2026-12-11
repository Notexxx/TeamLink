package teamlink.client

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class ClientNavigationTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun managerOpensProjectManagementAndCommunications() = withClient(ClientKind.MANAGER) {
        click("Войти")
        await("+ Новый проект")
        await("Закрыть тему")
        click("Сводка")
        await("Сводка · Сайт клиента")
        click("Закрыть")
        click("Диалоги")
        await("Личные диалоги")
        click("Входящие")
        await("+ Написать письмо")
    }

    @Test
    fun workspaceOpensDiscussionAndMaterialsWithoutManagementActions() = withClient(ClientKind.WORKSPACE) {
        click("Войти")
        await("Обсуждение")
        assertTrue(nodes().none { it.hasText("Закрыть тему") || it.hasText("+ Новый проект") })
        click("Материалы проекта (0)")
        await("В проекте пока нет файлов.")
        click("Входящие")
        click("Материалы к обсуждению")
        await("Ответить всем")
    }

    private fun withClient(kind: ClientKind, check: ImageComposeScene.() -> Unit) {
        val store = DemoStore(directory)
        val job = SupervisorJob()
        val scene = ImageComposeScene(width = 1320, height = 750, coroutineContext = job + Dispatchers.Unconfined) {
            TeamLinkTheme(kind) {
                TeamLinkScreen(kind, pickFiles = { emptyList() }, downloadPath = { null }, onNotice = {}, store)
            }
        }
        try {
            scene.check()
        } finally {
            scene.close()
            runBlocking { job.cancelAndJoin() }
        }
    }

    private fun ImageComposeScene.click(label: String) {
        val node = await(label, clickable = true)
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick)?.action, label)
        assertTrue(action.invoke(), label)
    }

    private fun ImageComposeScene.await(label: String, clickable: Boolean = false): SemanticsNode {
        repeat(75) {
            render().close()
            nodes().firstOrNull { it.hasText(label) && (!clickable || it.config.getOrNull(SemanticsActions.OnClick) != null) }
                ?.let { return it }
            Thread.sleep(25)
        }
        error("Элемент «$label» не найден. Видимый текст: " +
            nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } })
    }

    private fun ImageComposeScene.nodes() = semanticsOwners.flatMap { owner ->
        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
        walk(owner.rootSemanticsNode)
    }

    private fun SemanticsNode.hasText(label: String) =
        config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
}
