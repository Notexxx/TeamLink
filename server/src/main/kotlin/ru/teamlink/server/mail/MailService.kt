package ru.teamlink.server.mail

import org.slf4j.LoggerFactory
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.UserRecord
import ru.teamlink.server.auth.UserRepository
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.messaging.RealtimeEvent
import ru.teamlink.server.messaging.RealtimePublisher
import ru.teamlink.server.notifications.NoOpNotificationDispatcher
import ru.teamlink.server.notifications.NotificationDispatcher
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Letter
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SendLetter
import ru.teamlink.shared.model.NotificationType
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Бизнес-логика внутренней почты (ТП-09, ВИ-11): папки, приватность, вложения, WS-событие и e-mail дубли.
 */
class MailService(
    private val mailRepository: MailRepository,
    private val userRepository: UserRepository,
    private val realtimePublisher: RealtimePublisher,
    private val emailSender: EmailSender = NoOpEmailSender,
    private val clock: Clock = Clock.systemUTC(),
    private val notificationDispatcher: NotificationDispatcher = NoOpNotificationDispatcher,
) {
    private val logger = LoggerFactory.getLogger(MailService::class.java)

    fun listInbox(actor: AuthenticatedUser): List<Letter> =
        mailRepository.findInbox(actor.id).map { it.toDto(actor.id) }

    fun listSent(actor: AuthenticatedUser): List<Letter> =
        mailRepository.findSent(actor.id).map { it.toDto(actor.id) }

    fun getLetter(actor: AuthenticatedUser, letterId: Long): Letter {
        val letter = mailRepository.findById(letterId)
            ?: throw NotFoundException("Письмо не найдено.")

        if (!letter.isParticipant(actor.id)) {
            throw ForbiddenException("Нет доступа к этому письму.")
        }

        if (letter.isUnreadBy(actor.id)) {
            val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
            mailRepository.markAsRead(letterId, actor.id, now)
            return letter.toDto(actor.id).copy(read = true)
        }
        return letter.toDto(actor.id)
    }

    suspend fun sendLetter(actor: AuthenticatedUser, request: SendLetter): Letter {
        validateRequest(request)
        validateRecipientIds(actor, request.recipientIds)

        val recipients = resolveRecipients(request.recipientIds)
        val fileIds = validateFileIds(request.fileIds)
        val sender = userRepository.findById(actor.id)
            ?: throw NotFoundException("Отправитель не найден.")

        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        val saved = mailRepository.create(
            NewLetterData(
                senderId = actor.id,
                recipientIds = recipients.map { it.id }.toSet(),
                subject = request.subject.trim(),
                body = request.body.trim(),
                fileIds = fileIds,
                sentAt = now,
            ),
        )

        notificationDispatcher.dispatch(
            recipientIds = recipients.map { it.id },
            type = NotificationType.MAIL_RECEIVED,
            text = "Новое письмо от ${sender.fullName}: «${saved.subject}»",
            target = Destination(ResultKind.MAIL, saved.id),
        )
        notifyRecipientsRealtime(actor.id, saved.id, recipients)
        notifyRecipientsByEmail(sender, saved, recipients)
        return saved.toDto(actor.id)
    }

    private fun validateRequest(request: SendLetter) {
        request.error()?.let { throw BadRequestException(it) }
        val body = request.body.trim()
        if (body.length > MAX_BODY_LENGTH) {
            throw BadRequestException("Текст письма не должен превышать $MAX_BODY_LENGTH символов.")
        }
    }

    private fun validateRecipientIds(actor: AuthenticatedUser, recipientIds: Set<Long>) {
        if (recipientIds.any { it <= 0L }) {
            throw BadRequestException("Укажите корректных получателей.")
        }
        if (actor.id in recipientIds) {
            throw BadRequestException("Нельзя отправить письмо самому себе.")
        }
    }

    private fun resolveRecipients(recipientIds: Set<Long>): List<UserRecord> {
        val found = userRepository.findByIds(recipientIds)
        if (found.size != recipientIds.size) {
            throw NotFoundException("Один или несколько получателей не найдены.")
        }
        if (found.any { !it.isActive }) {
            throw ConflictException("Некоторые получатели недоступны.")
        }
        return found
    }

    private fun validateFileIds(rawFileIds: List<Long>): List<Long> {
        if (rawFileIds.any { it <= 0L }) {
            throw BadRequestException("Укажите корректные идентификаторы вложений.")
        }
        return rawFileIds.distinct()
    }

    private suspend fun notifyRecipientsRealtime(senderId: Long, letterId: Long, recipients: List<UserRecord>) {
        val event = RealtimeEvent(
            type = RealtimeEvent.MAIL_NEW,
            userId = senderId,
            letterId = letterId,
        )
        recipients.forEach { recipient ->
            realtimePublisher.notifyUser(recipient.id, event)
        }
    }

    private fun notifyRecipientsByEmail(
        sender: UserRecord,
        letter: LetterRecord,
        recipients: List<UserRecord>,
    ) {
        val subject = "[TeamLink] Новое письмо: ${letter.subject}"
        val body = buildNotificationBody(sender, letter)
        recipients
            .filter { it.emailNotify }
            .forEach { recipient ->
                val result = runCatching {
                    emailSender.send(OutgoingEmail(to = recipient.email, subject = subject, body = body))
                }
                if (result.isFailure) {
                    logger.warn(
                        "Не удалось отправить e-mail уведомление для {}: {}",
                        recipient.email,
                        result.exceptionOrNull()?.message,
                    )
                }
            }
    }

    companion object {
        const val MAX_BODY_LENGTH = 50_000
    }
}

private fun buildNotificationBody(sender: UserRecord, letter: LetterRecord): String = buildString {
    appendLine("Новое письмо в TeamLink")
    appendLine()
    appendLine("От: ${sender.fullName} (${sender.email})")
    appendLine("Тема: ${letter.subject}")
    if (letter.files.isNotEmpty()) {
        val fileNames = letter.files.joinToString(", ") { it.fileName }
        appendLine("Вложения (${letter.files.size}): $fileNames")
    }
    if (letter.body.isNotBlank()) {
        appendLine()
        appendLine(letter.body)
    }
    appendLine()
    append("Откройте TeamLink, чтобы прочитать письмо и скачать вложения.")
}
