package ru.teamlink.manager

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ensureActive
import ru.teamlink.client.ProjectApi
import ru.teamlink.client.ProjectFailure
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.ProjectMemberDto
import java.io.IOException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.toJavaInstant

@Composable
internal fun projectMembers(project: ProjectDto, api: ProjectApi, logout: () -> Unit, back: () -> Unit) {
    var editor by remember(project.id) { mutableStateOf(false) }
    var attempt by remember(project.id) { mutableIntStateOf(0) }
    var entries by remember(project.id, attempt) { mutableStateOf<List<ProjectMemberDto>?>(null) }
    var error by remember(project.id, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(project.id, attempt) {
        try {
            val members = api.members(project.id)
            ensureActive()
            entries = members.distinctBy { it.userId }.sortedWith(
                compareByDescending<ProjectMemberDto> { it.userId == project.ownerId }.thenBy { it.fullName },
            )
        } catch (failure: ProjectFailure) {
            ensureActive()
            if (failure.expired) logout() else error = failure.reason
        } catch (_: IOException) {
            ensureActive()
            error = "Не удалось загрузить состав проекта. Проверьте подключение."
        }
    }

    if (editor) {
        memberEditor(project, api, entries.orEmpty(), logout) { saved ->
            editor = false
            if (saved) attempt++
        }
    }
    Column(
        Modifier.width(620.dp).fillMaxHeight().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("← К проекту") }
            Text(
                project.name,
                Modifier.weight(1f).padding(start = 12.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text("Состав проекта", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (project.isArchived) Text("Архив · Только чтение", style = MaterialTheme.typography.labelLarge)
        if (!project.isArchived && entries != null) {
            OutlinedButton(onClick = { editor = true }) { Text("Изменить состав") }
        }
        val message = error
        val members = entries
        when {
            message != null -> {
                Text(message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { attempt++ }) { Text("Повторить") }
            }

            members == null -> LinearProgressIndicator(Modifier.fillMaxWidth())

            members.isEmpty() -> Text("В проекте пока нет участников.")

            else -> memberList(project.ownerId, members)
        }
    }
}

@Composable
private fun memberList(ownerId: Long, members: List<ProjectMemberDto>) {
    val state = rememberLazyListState()
    val date = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.systemDefault()) }
    Box(Modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxWidth().padding(end = 14.dp), state = state) {
            items(members, key = { it.userId }) { person ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(person.fullName, fontWeight = FontWeight.SemiBold)
                        Text(person.email, style = MaterialTheme.typography.bodyMedium)
                        if (person.userId == ownerId) {
                            Text("Владелец проекта", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text("В проекте с ${date.format(person.joinedAt.toJavaInstant())}")
                }
                HorizontalDivider()
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd))
    }
}
