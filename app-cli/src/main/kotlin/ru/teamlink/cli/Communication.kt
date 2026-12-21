package ru.teamlink.cli

import ru.teamlink.client.ChatApi
import ru.teamlink.client.HISTORY_PAGE
import ru.teamlink.client.MailApi
import ru.teamlink.client.MailDraft
import ru.teamlink.client.ProjectFailure
import ru.teamlink.client.messageLengthError
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.Letter
import ru.teamlink.shared.dto.OutgoingMessage
import java.util.UUID

private const val SUBJECT_LIMIT = 300

internal suspend fun Workspace.chat(peerId: Long? = null) {
    val channel = api.chat(session)
    val peer = contact(channel, peerId)
    conversation(channel, peer)
}

private suspend fun Workspace.contact(channel: ChatApi, peerId: Long?): Contact {
    val people = channel.contacts().filterNot { it.id == user.id }
    return if (peerId == null) {
        choose("Контакты", people) {
            val status = if (it.online) "в сети" else "не в сети"
            "${it.address()} · $status · новых сообщений ${it.unread}"
        }
    } else {
        people.find { it.id == peerId } ?: throw ProjectFailure("Собеседник недоступен.")
    }
}

private suspend fun Workspace.conversation(channel: ChatApi, peer: Contact) {
    var before: Long? = null
    var pending: OutgoingMessage? = null
    menu("Диалог · ${peer.fullName}") {
        val earlier = showHistory(channel, peer, before)
        option("Отправить сообщение") {
            val text = value("Сообщение").trim()
            messageLengthError(text)?.let { throw ProjectFailure(it) }
            // После обрыва связи повтор того же текста использует прежний client_id.
            val request = pending?.takeIf { it.body == text }
                ?: OutgoingMessage(peer.id, text, UUID.randomUUID().toString())
            pending = request
            val sent = channel.send(request)
            if (sent.senderId != user.id || sent.recipientId != peer.id) {
                throw ProjectFailure("Сервер не подтвердил отправку.")
            }
            pending = null
            before = null
            say("Сообщение отправлено.")
        }
        option("К последним сообщениям") { before = null }
        if (earlier != null) option("Предыдущие сообщения") { before = earlier }
    }
}

private suspend fun Workspace.showHistory(channel: ChatApi, peer: Contact, before: Long?): Long? {
    val rows = channel.history(peer.id, before).sortedBy { it.id }
    if (rows.any { !it.belongsTo(user.id, peer.id) || (before != null && it.id >= before) }) {
        throw ProjectFailure("Сервер вернул неверную страницу диалога.")
    }
    if (rows.isEmpty()) say(if (before == null) "Сообщений пока нет." else "Начало диалога.")
    rows.forEach {
        val sender = if (it.senderId == user.id) "Вы" else peer.fullName
        val read = if (it.senderId == user.id && it.read) " · прочитано" else ""
        say("[${it.sentAt.stamp()}$read] $sender — ${it.body}")
    }
    rows.lastOrNull { it.senderId == peer.id && !it.read }?.let { channel.readMessages(peer.id, it.id) }
    return rows.firstOrNull()?.id?.takeIf { rows.size == HISTORY_PAGE }
}

internal suspend fun Workspace.mail(letterId: Long? = null) {
    val box = api.mail(session)
    if (letterId != null) return showLetter(box, letterId)
    menu("Внутренняя почта") {
        option("Входящие") { folder(box, sent = false) }
        option("Отправленные") { folder(box, sent = true) }
        option("Написать письмо") { compose(box) }
    }
}

private suspend fun Workspace.folder(box: MailApi, sent: Boolean) {
    val title = if (sent) "Отправленные" else "Входящие"
    val selected = choose(title, box.mail(sent)) { row ->
        val party = if (sent) row.recipients.joinToString { it.fullName } else row.sender.fullName
        val unread = if (sent || row.read) "" else "Новое · "
        "$unread${row.sentAt.stamp()} · $party · ${row.subject}"
    }
    showLetter(box, selected.id)
}

private suspend fun Workspace.showLetter(box: MailApi, id: Long) {
    val letter = box.letter(id)
    say("${letter.subject} · ${letter.sentAt.stamp()}")
    say("Отправитель — ${letter.sender.fullName}")
    say("Получатели — ${letter.recipients.joinToString { it.fullName }}")
    say(letter.body)
    letter.files.forEach { say("Вложение — ${it.name} (${it.size} Б)") }
    menu("Письмо") {
        option("Ответить") { compose(box, letter) }
        option("Ответить всем") { compose(box, letter, all = true) }
        if (letter.files.isNotEmpty()) option("Скачать вложение") { download(box.attachments, letter.files) }
    }
}

private suspend fun Workspace.compose(box: MailApi, source: Letter? = null, all: Boolean = false) {
    val people = api.chat(session).contacts().filterNot { it.id == user.id }
    val ids = source?.replyTo(user.id, all) ?: recipients(people)
    val selected = people.filter { it.id in ids }
    if (selected.isEmpty() || selected.size != ids.size) throw ProjectFailure("Получатель недоступен.")
    say("Кому — ${selected.joinToString { it.address() }}")
    val subject = source?.let {
        val reply = "Re: ${it.subject.removePrefix("Re: ")}"
        reply.takeIf { title -> title.length <= SUBJECT_LIMIT } ?: it.subject
    } ?: value("Тема письма")
    if (source != null) say("Тема — $subject")
    val draft = MailDraft(ids, subject, ask("Текст письма"), attachments())
    if (confirm("Отправить письмо?")) {
        box.post(draft)
        say("Письмо отправлено.")
    }
}

private fun Workspace.recipients(people: List<Contact>): Set<Long> {
    val ids = mutableSetOf<Long>()
    do {
        val available = people.filterNot { it.id in ids }
        ids += choose("Получатель", available) { it.address() }.id
    } while (ids.size < people.size && confirm("Добавить ещё получателя?"))
    return ids
}

private fun Contact.address() = "$fullName <$email>"
