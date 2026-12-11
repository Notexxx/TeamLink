package teamlink.client

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscussionPane(
    project: Project,
    topic: Topic,
    canManage: Boolean,
    showMaterials: Boolean,
    data: DemoData,
    person: Person,
    focusedComment: String?,
    busy: Boolean,
    modifier: Modifier,
    onChangeCategory: (TopicLabel) -> Unit,
    onEditTopic: () -> Unit,
    onToggleStatus: () -> Unit,
    onPickFiles: () -> List<Path>,
    onComment: (String, List<Path>, () -> Unit) -> Unit,
    onDownload: (Attachment) -> Unit,
    onEditComment: (Comment) -> Unit,
    onOpenTopic: (String) -> Unit,
) {
    var materials by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<List<Path>>(emptyList()) }
    val commentsState = rememberLazyListState()
    LaunchedEffect(focusedComment) {
        if (focusedComment != null) {
            materials = false
            val index = topic.comments.indexOfFirst { it.id == focusedComment }
            if (index >= 0) commentsState.scrollToItem(index + if (topic.body.isNotBlank()) 2 else 1)
        }
    }
    val files = project.topics.flatMap { entry ->
        entry.comments.flatMap { comment -> comment.files.map { ProjectFile(entry, comment, it) } }
    }

    Surface(modifier, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(topic.title, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CategoryLabel(project.label(topic))
                Text(
                    "${statusText(topic)}  ·  ${data.personName(topic.authorId)}  ·  ${formatDate(topic.createdAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            if (canManage) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceMenu("Категория", project.labels(), TopicLabel::name, enabled = !busy, onSelect = onChangeCategory)
                    TextButton(onEditTopic, enabled = !busy) { Text("Редактировать") }
                    OutlinedButton(onToggleStatus, enabled = !busy) {
                        Text(if (topic.closed) "Открыть тему повторно" else "Закрыть тему")
                    }
                }
            }

            if (showMaterials) {
                SecondaryTabRow(selectedTabIndex = if (materials) 1 else 0) {
                    Tab(!materials, { materials = false }, text = { Text("Обсуждение") })
                    Tab(materials, { materials = true }, text = { Text("Материалы проекта (${files.size})") })
                }
            } else {
                HorizontalDivider()
            }

            if (materials) {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (files.isEmpty()) item { Text("В проекте пока нет файлов.", Modifier.padding(top = 12.dp)) }
                    items(files, key = { it.attachment.id }) { file ->
                        Text(
                            "${data.personName(file.comment.authorId)} · ${formatDate(file.comment.createdAt)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton({ onOpenTopic(file.topic.id); materials = false }) { Text(file.topic.title) }
                        AttachmentButton(file.attachment, !busy, onDownload)
                        HorizontalDivider()
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), state = commentsState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (topic.body.isNotBlank()) item { Text(topic.body, style = MaterialTheme.typography.bodyLarge) }
                    item {
                        Text("Комментарии", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                        if (topic.comments.isEmpty()) Text("Комментариев пока нет.", style = MaterialTheme.typography.bodySmall)
                    }
                    items(topic.comments, key = Comment::id) { comment ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (comment.id == focusedComment) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(data.personName(comment.authorId), style = MaterialTheme.typography.titleSmall)
                                    SecondaryText(formatDate(comment.createdAt) + if (comment.editedAt != null) " · изменено" else "")
                                }
                                if (comment.authorId == person.id && !project.archived && !topic.closed) {
                                    TextButton({ onEditComment(comment) }, enabled = !busy) { Text("Редактировать") }
                                }
                                Text(comment.body, style = MaterialTheme.typography.bodyMedium)
                                comment.files.forEach { AttachmentButton(it, !busy, onDownload) }
                            }
                        }
                    }
                }
                if (project.archived || topic.closed) {
                    Text(if (project.archived) "Проект в архиве. Доступно только чтение." else "Тема закрыта.", style = MaterialTheme.typography.labelLarge)
                } else {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Комментарий") },
                        enabled = !busy,
                        minLines = 2,
                        maxLines = 4,
                    )
                    Column(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                        FileDraft(pending, busy, onPickFiles, { pending = it }, limit = MAX_ATTACHMENTS)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                onComment(draft, pending) {
                                    draft = ""
                                    pending = emptyList()
                                }
                            },
                            enabled = !busy && draft.isNotBlank(),
                        ) { Text("Отправить") }
                    }
                }
            }
        }
    }
}

private data class ProjectFile(val topic: Topic, val comment: Comment, val attachment: Attachment)

@Composable
internal fun AttachmentButton(attachment: Attachment, enabled: Boolean, onDownload: (Attachment) -> Unit) {
    TextButton(onClick = { onDownload(attachment) }, enabled = enabled) {
        Text("Скачать ${attachment.name} (${attachment.size} Б)", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())
internal fun formatDate(value: String) = dateFormat.format(Instant.parse(value))
