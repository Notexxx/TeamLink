package ru.teamlink.client

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.ResultKind
import java.io.IOException

internal class SearchHub(
    val client: DesktopApi,
    val session: ClientSession,
    private val logout: () -> Unit,
    private val projects: ProjectNavigator,
    val route: (Destination) -> Unit,
) {
    val search = SearchState()
    var error by mutableStateOf<String?>(null)
    private var selected by mutableStateOf<Destination?>(null)
    private var panel by mutableStateOf<CommentPanel?>(null)

    fun open(target: Destination) {
        error = null
        if (target.kind == ResultKind.MAIL || target.kind == ResultKind.MESSAGE) {
            route(target)
        } else {
            selected = target
        }
    }

    @Composable
    fun content(home: @Composable () -> Unit) {
        val target = selected
        if (target == null) {
            home()
            return
        }
        LaunchedEffect(target) { load { resolve(target) } }
        val current = panel
        if (current != null) {
            current.content("← Назад")
        } else {
            Column {
                TextButton(onClick = ::back) { Text("← Назад") }
                error?.let { Text(it) } ?: LinearProgressIndicator()
            }
        }
    }

    internal suspend fun resolve(target: Destination) {
        val project = client.myProjects(session).find { it.id == (target.projectId ?: target.id) }
            ?: throw ProjectFailure("Проект больше недоступен.")
        currentCoroutineContext().ensureActive()
        if (target.kind == ResultKind.PROJECT) {
            projects.openProject(project)
            back()
            return
        }
        val topics = client.topics(session)
        val topic = topics.list(project.id).find { it.id == (target.topicId ?: target.id) }
            ?: throw ProjectFailure("Тема больше недоступна.")
        val focus = target.id.takeIf { target.kind == ResultKind.COMMENT }
        val label = topics.categories(project.id).find { it.id == topic.categoryId }?.name ?: "Без категории"
        currentCoroutineContext().ensureActive()
        panel = CommentPanel(topics.comments, session.user.id, topic, project.isArchived, logout, label, focus, ::back)
    }

    fun back() {
        panel = null
        selected = null
        error = null
    }

    suspend fun load(action: suspend () -> Unit) {
        error = null
        try {
            action()
        } catch (issue: ProjectFailure) {
            currentCoroutineContext().ensureActive()
            if (issue.expired) logout() else error = issue.reason
        } catch (_: IOException) {
            error = "Не удалось получить данные. Повторите попытку."
        }
    }
}
