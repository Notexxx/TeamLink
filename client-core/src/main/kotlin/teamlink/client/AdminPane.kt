package teamlink.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun AdminPane(
    data: DemoData,
    busy: Boolean,
    modifier: Modifier,
    onAccount: (Person?) -> Unit,
    onTransfer: (Project) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    val users = data.people.filter {
        it.name.contains(search.trim(), true) || it.email.contains(search.trim(), true)
    }.sortedBy(Person::name)
    Row(modifier) {
        Surface(Modifier.width(360.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Учётные записи", style = MaterialTheme.typography.headlineSmall)
                Button({ onAccount(null) }, enabled = !busy) { Text("+ Создать учётную запись") }
                Field(search, { search = it }, "Имя или e-mail", busy = false)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (users.isEmpty()) item { SecondaryText("Учётные записи не найдены.") }
                    items(users, key = Person::id) { person ->
                        ListCard(false, { if (!busy) onAccount(person) }) {
                            Text(person.name, style = MaterialTheme.typography.titleSmall)
                            SecondaryText(person.email)
                            SecondaryText(person.role.label + if (person.active) "" else " · Заблокирован")
                        }
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight().padding(22.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item {
                Text("Владельцы проектов", style = MaterialTheme.typography.headlineSmall)
                HorizontalDivider(Modifier.padding(top = 12.dp))
            }
            if (data.projects.isEmpty()) item { SecondaryText("Проектов пока нет.") }
            items(data.projects, key = Project::id) { project ->
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(project.title, style = MaterialTheme.typography.titleMedium)
                        SecondaryText(data.personName(project.ownerId))
                    }
                    TextButton({ onTransfer(project) }, enabled = !busy) { Text("Передать проект") }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun AccountDialog(
    account: Person?,
    currentUser: Person,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    save: (String, String, Role, Boolean) -> Unit,
) {
    var name by remember { mutableStateOf(account?.name.orEmpty()) }
    var email by remember { mutableStateOf(account?.email.orEmpty()) }
    var role by remember { mutableStateOf(account?.role ?: Role.EXECUTOR) }
    var active by remember { mutableStateOf(account?.active ?: true) }
    val other = account?.id != currentUser.id
    FormDialog(if (account == null) "Создать учётную запись" else "Редактировать учётную запись",
        busy, error, close, onSubmit = { save(name, email, role, active) }) {
        Field(name, { name = it }, "ФИО", busy)
        Field(email, { email = it }, "E-mail", busy)
        ChoiceMenu(role.label, Role.entries, Role::label, enabled = !busy && other, onSelect = { role = it })
        CheckRow("Доступ разрешён", active, !busy && other) { active = it }
    }
}

@Composable
internal fun TransferDialog(
    project: Project,
    data: DemoData,
    busy: Boolean,
    error: String?,
    close: () -> Unit,
    transfer: (String) -> Unit,
) {
    val managers = data.people.filter { it.role == Role.MANAGER && it.active && it.id != project.ownerId }
    var managerId by remember { mutableStateOf<String?>(null) }
    val submit = managerId?.let { id -> { transfer(id) } }
    FormDialog("Передать проект «${project.title}»", busy, error, close, "Передать", onSubmit = submit) {
        if (managers.isEmpty()) SecondaryText("Нет другого активного менеджера.")
        managers.forEach { manager ->
            CheckRow(manager.name, manager.id == managerId, !busy) { managerId = if (it) manager.id else null }
        }
    }
}
