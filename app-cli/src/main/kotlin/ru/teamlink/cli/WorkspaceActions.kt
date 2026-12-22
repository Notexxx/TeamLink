package ru.teamlink.cli

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import ru.teamlink.client.FileApi
import ru.teamlink.client.LiveEvent
import ru.teamlink.client.PendingFile
import ru.teamlink.client.ProjectFailure
import ru.teamlink.client.readFiles
import ru.teamlink.client.timeLabel
import ru.teamlink.client.writeDownload
import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.model.Role
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Instant

internal val Role.label: String
    get() = when (this) {
        Role.MANAGER -> "Менеджер"
        Role.EXECUTOR -> "Исполнитель"
        Role.ADMIN -> "Администратор"
    }

internal fun Instant.stamp(): String = timeLabel(this)

internal suspend fun Workspace.home() = coroutineScope {
    val changed = AtomicBoolean(true)
    val listener = launch(Dispatchers.IO) {
        api.chat(session).events.collect { if (it is LiveEvent.Refresh) changed.set(true) }
    }
    try {
        var unread = 0
        menu("${user.fullName} · ${user.role.label}") {
            if (changed.getAndSet(false)) unread = api.notices.list(session).count { !it.read }
            option("Проекты") { projects() }
            option("Чат") { chat() }
            option("Внутренняя почта") { mail() }
            option("Поиск") { search() }
            option("Уведомления · новых $unread") {
                changed.set(true)
                notices()
            }
            option("Профиль") { profile() }
            if (user.role == Role.ADMIN) option("Администрирование") { admin() }
        }
    } finally {
        listener.cancelAndJoin()
    }
}

private suspend fun Workspace.search() {
    val matches = api.search.find(session, value("Поисковый запрос"))
    val hit = choose("Результаты", matches) { "${it.title} · ${it.context} · ${it.preview}" }
    open(hit.target)
}

private suspend fun Workspace.notices() = menu("Уведомления") {
    val rows = api.notices.list(session)
    val unread = rows.filterNot { it.read }.map { it.id }.toSet()
    if (rows.isEmpty()) say("Уведомлений нет.")
    rows.forEach { say("${if (it.read) " " else "*"} ${it.time.stamp()} · ${it.text}") }
    if (rows.isNotEmpty()) {
        option("Открыть") {
            val item = choose("Уведомление", rows) { "${it.time.stamp()} · ${it.text}" }
            if (!item.read) api.notices.mark(session, setOf(item.id))
            open(item.target)
        }
    }
    if (unread.isNotEmpty()) option("Прочитать все") { api.notices.mark(session, unread) }
}

private suspend fun Workspace.open(target: Destination) {
    fun missing(): Nothing = throw ProjectFailure("Объект недоступен.")
    when (target.kind) {
        ResultKind.PROJECT -> project(target.id)
        ResultKind.TOPIC -> discussion(target.projectId ?: missing(), target.id)
        ResultKind.COMMENT -> discussion(target.projectId ?: missing(), target.topicId ?: missing(), target.id)
        ResultKind.MESSAGE -> chat(target.peerId ?: missing())
        ResultKind.MAIL -> mail(target.id)
    }
}

internal suspend fun Workspace.attachments(): List<PendingFile> {
    val paths = ask("Пути к файлам через ; (Enter — без вложений)")
    val files = paths.split(';').filter { it.isNotBlank() }.map { File(it.trim().removeSurrounding("\"")) }
    return readFiles(files, FILE_LIMIT)
}

internal suspend fun Workspace.download(api: FileApi, files: List<Attachment>) {
    val item = choose("Вложения", files) { "${it.name} · ${it.size} Б" }
    val file = File(value("Куда сохранить (полный путь с именем файла)").removeSurrounding("\""))
    writeDownload(file, api.download(item.id))
    say("Сохранено в ${file.absolutePath}")
}
