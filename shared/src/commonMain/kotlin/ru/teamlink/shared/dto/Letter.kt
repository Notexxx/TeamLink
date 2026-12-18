package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class Letter(
    val id: Long,
    val sender: TopicAuthor,
    val recipients: List<TopicAuthor>,
    val subject: String,
    val body: String,
    val sentAt: Instant,
    val files: List<Attachment> = emptyList(),
    val read: Boolean = false,
) {
    fun replyTo(me: Long, all: Boolean): Set<Long> {
        val people = if (all || me == sender.id) recipients.map { it.id } else emptyList()
        return (people.toSet() + sender.id) - me
    }
}

@Serializable
data class SendLetter(
    val recipientIds: Set<Long>,
    val subject: String,
    val body: String,
    val fileIds: List<Long>,
) {
    fun error(): String? = when {
        recipientIds.isEmpty() -> "Выберите получателей."
        subject.isBlank() -> "Введите тему письма."
        subject.trim().length > MAX_SUBJECT -> "В теме допустимо до $MAX_SUBJECT символов."
        body.isBlank() && fileIds.isEmpty() -> "Введите текст письма или прикрепите файл."
        fileIds.size > FILE_LIMIT -> "Можно прикрепить до $FILE_LIMIT файлов."
        else -> null
    }
}

private const val MAX_SUBJECT = 300
