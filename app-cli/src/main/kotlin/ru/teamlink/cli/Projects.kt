package ru.teamlink.cli

import ru.teamlink.client.ProjectFailure
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.ProjectDto
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicCategory
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus

private val Workspace.adminAccess: Boolean
    get() = user.role == Role.ADMIN && !demo

private fun Workspace.manages(row: ProjectDto) = adminAccess || (user.id == row.ownerId && user.role == Role.MANAGER)

private suspend fun Workspace.visibleProject(id: Long) =
    api.myProjects(session).find { it.id == id } ?: throw ProjectFailure("Проект недоступен.")

internal suspend fun Workspace.projects() = menu("Проекты") {
    option("Открыть проект") {
        val selected = choose("Мои проекты", api.myProjects(session)) {
            val prefix = if (it.isArchived) "[Архив] " else ""
            "$prefix${it.name} · участников ${it.memberCount} · новых комментариев ${it.unreadCommentCount ?: 0}"
        }
        project(selected.id)
    }
    if (user.role == Role.MANAGER || adminAccess) {
        option("Создать проект") {
            val request = CreateProjectRequest(value("Название"), ask("Описание"))
            say("Создан проект «${api.projects(session).create(request).name}».")
        }
    }
}

internal suspend fun Workspace.project(id: Long) {
    menu("Проект") {
        val row = visibleProject(id)
        val writable = !row.isArchived
        val owner = manages(row)
        say("${row.name} · участников ${row.memberCount} · открытых тем ${row.openTopicCount}")
        say(row.description)
        if (!writable) say("Архив · только чтение")
        option("Темы") { browse(id, false) }
        option("Темы с фильтрами") { browse(id, true) }
        option("Материалы") { materials(id) }
        if (writable) {
            option("Создать тему") {
                val item = api.topics(session).create(id, draft(id))
                say("Создана тема «${item.title}».")
            }
        }
        if (owner || !demo) option("Участники") { members(id) }
        option("Категории") { categories(id) }
        if (owner) {
            val service = api.projects(session)
            if (writable) {
                option("Изменить проект") {
                    val name = ask("Название (Enter — оставить)").ifBlank { row.name }
                    val description = ask("Описание (Enter — оставить, - — очистить)").ifBlank { row.description }
                    service.update(id, UpdateProjectRequest(name, description.takeUnless { it == "-" }.orEmpty()))
                }
            }
            option(if (writable) "В архив" else "Восстановить") {
                if (confirm("Изменить статус проекта «${row.name}»?")) {
                    service.update(id, UpdateProjectRequest(isArchived = writable))
                }
            }
        }
    }
}

private suspend fun Workspace.members(id: Long) = menu("Участники") {
    val row = visibleProject(id)
    val service = api.projects(session)
    val team = service.members(row.id)
    team.forEach { say("${it.fullName} · ${it.email} · ${it.joinedAt.stamp()}") }
    if (manages(row) && !row.isArchived) {
        option("Добавить") {
            val ids = team.map { it.userId }.toSet()
            val people = service.directory().filterNot { it.id in ids }
            val pick = choose("Сотрудники", people) { "${it.fullName} · ${it.email}" }
            service.setMember(row.id, pick.id, true)
        }
        option("Исключить") {
            val others = team.filterNot { it.userId == row.ownerId }
            val pick = choose("Участник", others) { "${it.fullName} · ${it.email}" }
            if (confirm("Исключить ${pick.fullName}?")) service.setMember(row.id, pick.userId, false)
        }
    }
}

private suspend fun Workspace.categories(id: Long) = menu("Категории") {
    val row = visibleProject(id)
    val service = api.topics(session)
    val list = service.categories(id)
    list.forEach { say("${it.name} · ${it.color}") }
    if (!row.isArchived && manages(row)) {
        option("Создать категорию") { service.category(id, null, categoryChange()) }
        option("Изменить свою категорию") {
            val pick = choose("Категория", list.filter { it.projectId == id }) { it.name }
            service.category(id, pick.id, categoryChange(pick))
        }
    }
}

private fun Workspace.categoryChange(old: TopicCategory? = null) =
    CategoryChange(value("Название"), ask("Цвет #RRGGBB").ifBlank { old?.color ?: "#167456" })

private suspend fun Workspace.draft(id: Long): TopicDraft {
    val category = choose("Категория", api.topics(session).categories(id)) { it.name }
    return TopicDraft(value("Заголовок"), ask("Текст"), category.id)
}

private val Topic.stateLabel: String
    get() = if (status == TopicStatus.OPEN) "Открыта" else "Закрыта"

private suspend fun Workspace.browse(id: Long, filter: Boolean) {
    val service = api.topics(session)
    val categories = service.categories(id).associate { it.id to it.name }
    val query = if (filter) ask("Категория, статус, автор или заголовок") else ""
    val topics = service.list(id).sortedByDescending { it.lastActivityAt }

    fun label(t: Topic) = "${t.title} · ${t.stateLabel} · ${categories[t.categoryId]} · ${t.author.fullName}"

    val pick = choose("Темы", topics.filter { label(it).contains(query, ignoreCase = true) }, ::label)
    discussion(id, pick.id)
}

internal suspend fun Workspace.discussion(id: Long, topicId: Long, comment: Long? = null) = menu("Обсуждение") {
    val row = visibleProject(id)
    val service = api.topics(session)
    val topic = service.list(id).find { it.id == topicId } ?: throw ProjectFailure("Тема недоступна.")
    val category = service.categories(id).find { it.id == topic.categoryId }
    val active = topic.status == TopicStatus.OPEN
    say("${topic.title} · ${topic.stateLabel} · ${category?.name} · ${topic.author.fullName}")
    say(topic.body)
    val replies = service.comments
    val rows = replies.list(topicId)
    rows.forEach {
        val changed = if (it.editedAt != null) " · изменено" else ""
        val marker = if (comment == it.id) "→ " else ""
        say("$marker${it.author.fullName} · ${it.createdAt.stamp()}$changed · ${it.body}")
        it.files.forEach { file -> say("  ${file.name} · ${file.size} Б") }
    }
    rows.maxOfOrNull { it.id }?.let { replies.markRead(topicId, it) }
    if (active && !row.isArchived) {
        option("Комментировать") { replies.add(topicId, value("Комментарий"), attachments()) }
        option("Изменить свой комментарий") {
            val own = rows.filter { it.author.id == user.id }
            val pick = choose("Комментарий", own) { it.body }
            replies.edit(pick.id, value("Новый текст"))
        }
    }
    option("Скачать вложение") { download(replies.attachments, rows.flatMap { it.files }) }
    if (manages(row) && !row.isArchived) {
        option("Изменить тему и категорию") {
            val edit = draft(id)
            service.update(topicId, TopicChange(edit.title, edit.body, edit.categoryId))
        }
        option(if (active) "Закрыть тему" else "Открыть заново") {
            service.update(topicId, TopicChange(status = if (active) TopicStatus.CLOSED else TopicStatus.OPEN))
        }
    }
}

private suspend fun Workspace.materials(id: Long) {
    val service = api.topics(session)
    val files = service.list(id).flatMap { topic ->
        service.comments.list(topic.id).flatMap { note ->
            note.files.onEach {
                say("${it.name} · ${topic.title} · ${note.author.fullName} · ${note.createdAt.stamp()}")
            }
        }
    }
    download(service.comments.attachments, files)
}
