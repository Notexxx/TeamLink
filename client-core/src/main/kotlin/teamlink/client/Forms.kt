package teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.extension
import kotlin.io.path.name

@Composable
internal fun FormDialog(
    title: String,
    busy: Boolean,
    error: String?,
    onClose: () -> Unit,
    submitLabel: String = "Сохранить",
    onSubmit: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(title) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                content()
            }
        },
        confirmButton = {
            if (onSubmit != null) Button(onSubmit, enabled = !busy) { Text(submitLabel) }
            else TextButton(onClose, enabled = !busy) { Text("Закрыть") }
        },
        dismissButton = {
            if (onSubmit != null) TextButton(onClose, enabled = !busy) { Text("Отмена") }
        },
    )
}

@Composable
internal fun ProjectDialog(project: Project?, busy: Boolean, error: String?, close: () -> Unit, save: (String, String) -> Unit) {
    var name by remember { mutableStateOf(project?.title.orEmpty()) }
    var description by remember { mutableStateOf(project?.description.orEmpty()) }
    FormDialog(if (project == null) "Новый проект" else "Редактировать проект", busy, error, close,
        onSubmit = { save(name, description) }) {
        Field(name, { name = it }, "Название", busy)
        Field(description, { description = it }, "Описание", busy, lines = 3)
    }
}

@Composable
internal fun TopicDialog(
    project: Project,
    topic: Topic?,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    save: (String, String, TopicLabel) -> Unit,
) {
    var title by remember { mutableStateOf(topic?.title.orEmpty()) }
    var body by remember { mutableStateOf(topic?.body.orEmpty()) }
    var label by remember { mutableStateOf(topic?.let(project::label) ?: project.labels().first()) }
    FormDialog(if (topic == null) "Новая тема" else "Редактировать тему", busy, error, close,
        onSubmit = { save(title, body, label) }) {
        Field(title, { title = it }, "Заголовок", busy)
        Field(body, { body = it }, "Описание", busy, lines = 3)
        ChoiceMenu(label.name, project.labels(), TopicLabel::name, enabled = !busy, onSelect = { label = it })
    }
}

@Composable
internal fun MembersDialog(
    project: Project,
    data: DemoData,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    save: (Person, Boolean) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<Person?>(null) }
    val member = remove
    if (member != null) {
        FormDialog("Исключить участника?", busy, error, { remove = null }, "Исключить",
            onSubmit = { save(member, false); remove = null }) {
            Text("${member.name} потеряет доступ к проекту. История комментариев сохранится.")
        }
    } else {
        FormDialog("Участники проекта", busy, error, close) {
            Field(query, { query = it }, "Имя или e-mail", busy)
            val people = data.people.filter {
                (it.active || it.id in project.memberIds) &&
                    (it.name.contains(query.trim(), true) || it.email.contains(query.trim(), true))
            }.sortedWith(compareByDescending<Person> { it.id in project.memberIds }.thenBy { it.name })
            if (people.isEmpty()) SecondaryText("Сотрудники не найдены.")
            people.forEach { person ->
                val included = person.id in project.memberIds
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(person.name)
                        SecondaryText(person.email)
                        if (included) {
                            val date = project.joinedAt[person.id]
                            SecondaryText(when {
                                person.id == project.ownerId -> "Владелец"
                                date != null -> "В проекте с ${formatDate(date)}"
                                else -> "Участник"
                            })
                        }
                    }
                    if (person.id != project.ownerId) {
                        TextButton({ if (included) remove = person else save(person, true) }, enabled = !busy) {
                            Text(if (included) "Исключить" else "Добавить")
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun SummaryDialog(project: Project, close: () -> Unit) {
    FormDialog("Сводка · ${project.title}", false, null, close) {
        Text("${project.memberIds.size} уч. · ${project.topics.count { !it.closed }} открытых · ${project.topics.count { it.closed }} закрытых")
        project.labels().forEach { label ->
            val count = project.topics.count { project.label(it) == label }
            if (count > 0) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CategoryLabel(label)
                SecondaryText(count.toString())
            }
        }
        if (project.topics.isNotEmpty()) {
            PaneLabel("Последняя активность")
            project.topics.sortedByDescending { Instant.parse(it.lastActivity) }.take(5).forEach {
                Text(it.title)
                SecondaryText(formatDate(it.lastActivity))
            }
        }
    }
}

private data class CategoryColor(val label: String, val value: Long)
private val categoryColors = listOf(
    CategoryColor("Синий", 0xFF2456A6), CategoryColor("Зелёный", 0xFF167456),
    CategoryColor("Фиолетовый", 0xFF6832B5), CategoryColor("Оранжевый", 0xFFB44F11),
)

@Composable
internal fun CategoriesDialog(
    project: Project,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    save: (String?, String, Long, () -> Unit) -> Unit,
) {
    var categoryId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(categoryColors.first()) }
    FormDialog("Категории проекта", busy, error, close, if (categoryId == null) "Добавить" else "Сохранить",
        onSubmit = { save(categoryId, name, color.value) { categoryId = null; name = "" } }) {
        project.labels().forEach { label ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                CategoryLabel(label)
                label.custom?.let { custom ->
                    TextButton({
                        categoryId = custom.id
                        name = custom.name
                        color = categoryColors.find { it.value == custom.color } ?: categoryColors.first()
                    }, enabled = !busy) { Text("Изменить") }
                }
            }
        }
        HorizontalDivider()
        Field(name, { name = it }, if (categoryId == null) "Новая категория" else "Название категории", busy)
        ChoiceMenu(color.label, categoryColors, CategoryColor::label, enabled = !busy, onSelect = { color = it })
        if (categoryId != null) TextButton({ categoryId = null; name = "" }, enabled = !busy) { Text("Новая категория") }
    }
}

@Composable
internal fun ProfileDialog(person: Person, busy: Boolean, error: String?, close: () -> Unit, save: (String, String, Boolean) -> Unit) {
    var name by remember { mutableStateOf(person.name) }
    var position by remember { mutableStateOf(person.position) }
    var emailNotifications by remember { mutableStateOf(person.emailNotifications) }
    FormDialog("Профиль", busy, error, close, onSubmit = { save(name, position, emailNotifications) }) {
        SecondaryText("${person.email} · ${person.role.label}")
        Field(name, { name = it }, "ФИО", busy)
        Field(position, { position = it }, "Должность", busy)
        CheckRow("Уведомления на e-mail", emailNotifications, !busy) { emailNotifications = it }
    }
}

@Composable
internal fun WriteLetterDialog(
    draft: LetterDraft,
    contacts: List<Person>,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    pickFiles: () -> List<Path>,
    send: (Set<String>, String, String, List<Path>) -> Unit,
) {
    var recipients by remember { mutableStateOf(draft.recipients) }
    var subject by remember { mutableStateOf(draft.subject) }
    var body by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<Path>>(emptyList()) }
    FormDialog("Новое письмо", busy, error, close, "Отправить", onSubmit = { send(recipients, subject, body, files) }) {
        PaneLabel("Получатели")
        if (contacts.isEmpty()) SecondaryText("Доступных получателей нет.")
        contacts.forEach { person ->
            CheckRow(person.name, person.id in recipients, !busy) {
                recipients = if (it) recipients + person.id else recipients - person.id
            }
        }
        Field(subject, { subject = it }, "Тема", busy)
        Field(body, { body = it }, "Текст письма", busy, lines = 3)
        FileDraft(files, busy, pickFiles, { files = it })
    }
}

@Composable
internal fun Field(value: String, onChange: (String) -> Unit, label: String, busy: Boolean, lines: Int = 1) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = !busy,
        singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines + 2,
    )
}

@Composable
internal fun CheckRow(label: String, selected: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, change, enabled = enabled)
        Text(label)
    }
}

@Composable
internal fun FileDraft(
    paths: List<Path>,
    busy: Boolean,
    onPick: () -> List<Path>,
    onChange: (List<Path>) -> Unit,
    limit: Int? = null,
) {
    var error by remember { mutableStateOf<String?>(null) }
    if (error != null) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
    paths.forEach { path ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(path.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton({ onChange(paths - path); error = null }, enabled = !busy) { Text("Убрать") }
        }
    }
    TextButton({
        val selected = (paths + onPick()).distinct()
        val invalid = selected.find {
            !Files.isRegularFile(it) || it.extension.lowercase() !in supportedExtensions ||
                runCatching { Files.size(it) }.getOrDefault(Long.MAX_VALUE) > MAX_FILE_SIZE
        }
        error = when {
            limit != null && selected.size > limit -> "Можно прикрепить до $limit файлов."
            invalid != null -> "Файл «${invalid.name}» не подходит. Проверьте формат и размер до 20 МБ."
            else -> null
        }
        if (error == null) onChange(selected)
    }, enabled = !busy) { Text("+ Прикрепить файл до 20 МБ") }
}
