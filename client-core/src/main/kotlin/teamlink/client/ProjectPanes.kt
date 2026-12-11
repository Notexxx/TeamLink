package teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun NavigationPane(
    kind: ClientKind,
    person: Person,
    data: DemoData,
    section: Section,
    projects: List<Project>,
    project: Project?,
    showArchive: Boolean,
    modifier: Modifier,
    onNavigate: (Destination) -> Unit,
    onArchiveFilter: () -> Unit,
    onNewProject: () -> Unit,
    onManage: (Management) -> Unit,
) {
    val manager = kind == ClientKind.MANAGER
    val isAdmin = manager && person.role == Role.ADMIN
    val inbox = data.letters.count { person.id in it.recipients && person.id !in it.readBy }
    val unread = data.messages.count { it.recipientId == person.id && !it.read }
    Surface(modifier, color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            item {
                PaneLabel(if (manager) "Проекты" else "Мои проекты")
                if (manager && person.role == Role.MANAGER) {
                    OutlinedButton(onNewProject, Modifier.fillMaxWidth()) { Text("+ Новый проект") }
                }
            }
            items(projects, key = Project::id) { entry ->
                ListCard(section == Section.PROJECTS && project?.id == entry.id, { onNavigate(Destination(Section.PROJECTS, entry.id)) }) {
                    Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val count = if (manager) {
                        "${entry.memberIds.size} уч. · ${entry.topics.count { !it.closed }} открытых тем"
                    } else {
                        val comments = data.notices.count { !it.read && it.userId == person.id &&
                            it.destination.projectId == entry.id && it.destination.commentId != null }
                        if (comments > 0) "Новых комментариев: $comments" else "Тем: ${entry.topics.size}"
                    }
                    SecondaryText(count)
                }
            }
            if (!isAdmin) item {
                TextButton(onArchiveFilter) { Text(if (showArchive) "Активные проекты" else "Архив проектов") }
            }
            item {
                PaneLabel("Общение")
                NavItem(Section.CHAT, section, unread, onNavigate)
                NavItem(Section.INBOX, section, inbox, onNavigate)
                NavItem(Section.SENT, section, 0, onNavigate)
            }
            if (manager && (project != null || isAdmin)) item {
                PaneLabel("Управление")
                if (project != null) {
                    Management.entries.forEach { action ->
                        if (!project.archived || action == Management.SUMMARY) {
                            TextButton({ onManage(action) }, Modifier.fillMaxWidth()) { Text(action.label) }
                        }
                    }
                }
                if (isAdmin) NavItem(Section.ADMIN, section, 0, onNavigate)
            }
        }
    }
}

@Composable
private fun NavItem(section: Section, current: Section, count: Int, onNavigate: (Destination) -> Unit) {
    ListCard(section == current, { onNavigate(Destination(section)) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (count > 0) CountLabel(count)
        }
    }
}

internal enum class Management(val label: String) {
    SUMMARY("Сводка"), MEMBERS("Участники"), CATEGORIES("Категории"),
}

private enum class StatusFilter(val label: String) {
    ALL("Все статусы"), OPEN("Открытые"), CLOSED("Закрытые")
}

@Composable
internal fun TopicsPane(
    project: Project,
    selected: String?,
    data: DemoData,
    manager: Boolean,
    modifier: Modifier,
    onTopic: (String) -> Unit,
    onNewTopic: () -> Unit,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
) {
    var status by remember(project.id) { mutableStateOf(StatusFilter.ALL) }
    var category by remember(project.id) { mutableStateOf<TopicLabel?>(null) }
    var author by remember(project.id) { mutableStateOf<String?>(null) }
    val authors = project.topics.map(Topic::authorId).distinct()
    val topics = project.topics.filter {
        (category == null || project.label(it).sameCategory(category)) && (author == null || it.authorId == author) &&
            when (status) {
                StatusFilter.ALL -> true
                StatusFilter.OPEN -> !it.closed
                StatusFilter.CLOSED -> it.closed
            }
    }.sortedByDescending { java.time.Instant.parse(it.lastActivity) }

    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(project.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (project.description.isNotBlank()) {
                Text(project.description, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (!project.archived) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onNewTopic) { Text("+ Новая тема") }
                    if (manager) TextButton(onEdit) { Text("Править проект") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val categories: List<TopicLabel?> = listOf(null) + project.labels()
                ChoiceMenu(
                    project.labels().find { it.sameCategory(category) }?.name ?: "Категория",
                    categories, { it?.name ?: "Все категории" }, modifier = Modifier.weight(1f),
                    onSelect = { category = it },
                )
                ChoiceMenu(status.label, StatusFilter.entries, { it.label }, onSelect = { status = it })
            }
            if (manager && authors.size > 1) {
                ChoiceMenu(author?.let(data::personName) ?: "Все авторы", listOf(null) + authors,
                    { it?.let(data::personName) ?: "Все авторы" }, onSelect = { author = it })
            }
            HorizontalDivider()
            if (topics.isEmpty()) {
                SecondaryText(if (project.topics.isEmpty()) "Тем пока нет." else "По этим фильтрам тем нет.")
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(topics, key = Topic::id) { topic ->
                    ListCard(selected == topic.id, { onTopic(topic.id) }) {
                        CategoryLabel(project.label(topic))
                        Text(topic.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        SecondaryText("${statusText(topic)} · Комментарии: ${topic.comments.size}")
                    }
                }
            }
            if (manager) TextButton(onArchive) { Text(if (project.archived) "Восстановить проект" else "Архивировать проект") }
        }
    }
}

private fun TopicLabel.sameCategory(other: TopicLabel?) =
    other != null && standard == other.standard && custom?.id == other.custom?.id

@Composable
internal fun EmptyPane(title: String, description: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (description.isNotBlank()) Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun CategoryLabel(label: TopicLabel) {
    val (background, foreground) = when (label.standard) {
        TopicCategory.TASK -> Color(0xFFDCEAFF) to Color(0xFF15498E)
        TopicCategory.BUG -> Color(0xFFFFE6E6) to Color(0xFF9D2432)
        TopicCategory.QUESTION -> Color(0xFFFFEED5) to Color(0xFF794703)
        TopicCategory.OTHER -> Color(0xFFE9E9F0) to Color(0xFF53546D)
    }
    val custom = label.custom?.let { Color(it.color) }
    Surface(
        color = custom?.copy(alpha = 0.13f)?.let { androidx.compose.ui.graphics.lerp(Color.White, custom, 0.16f) } ?: background,
        contentColor = if (custom != null) MaterialTheme.colorScheme.onSurface else foreground,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(label.name, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun <T> ChoiceMenu(
    name: String,
    items: List<T>,
    label: (T) -> String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" ▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { value ->
                DropdownMenuItem(text = { Text(label(value)) }, onClick = {
                    expanded = false
                    onSelect(value)
                })
            }
        }
    }
}

@Composable
internal fun ListCard(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            content()
        }
    }
}

@Composable
internal fun PaneLabel(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SecondaryText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CountLabel(count: Int) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Text(count.toString(), Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium)
    }
}

internal fun statusText(topic: Topic) = if (topic.closed) "Закрыта" else "Открыта"
