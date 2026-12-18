package ru.teamlink.client

import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.Letter
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.model.NotificationType
import kotlin.time.Clock

internal class TestMail(private val feed: TestNotices) {
    private val rows = mutableListOf<Letter>()
    private val opened = mutableSetOf<Pair<Long, Long>>()
    private val files = TestFiles()

    fun mailbox(user: CurrentUser, chat: ChatApi) = object : MailApi {
        private fun visible(row: Letter) = row.sender.id == user.id || row.recipients.any { it.id == user.id }

        override val attachments = files.access { id ->
            chat.contacts()
            rows.any { row -> visible(row) && row.files.any { it.id == id } }
        }

        override suspend fun mail(sent: Boolean): List<Letter> {
            chat.contacts()
            return rows.filter { visible(it) && (it.sender.id == user.id) == sent }.map {
                it.copy(read = sent || (user.id to it.id) in opened)
            }
        }

        override suspend fun letter(id: Long): Letter {
            chat.contacts()
            val letter = rows.find { it.id == id && visible(it) } ?: throw ProjectFailure("Письмо недоступно.")
            opened += user.id to id
            return letter.copy(read = true)
        }

        override suspend fun post(draft: MailDraft): Letter {
            val contacts = chat.contacts().associateBy { it.id }
            val recipients = draft.recipients.map {
                val person = contacts[it] ?: throw ProjectFailure("Получатель недоступен.")
                TopicAuthor(person.id, person.fullName)
            }
            val request = draft.prepare(attachments)
            val row = Letter(
                rows.size + 1L,
                TopicAuthor(user.id, user.fullName),
                recipients,
                request.subject,
                request.body,
                Clock.System.now(),
                request.fileIds.map(files::metadata),
            )
            rows.add(0, row)
            val target = Destination(ResultKind.MAIL, row.id)
            recipients.forEach { feed.emit(it.id, NotificationType.MAIL_RECEIVED, "Письмо «${row.subject}»", target) }
            return row.copy(read = true)
        }
    }
}
