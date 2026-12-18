package ru.teamlink.client

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.Letter
import java.io.IOException

internal enum class MailFolder(val title: String) {
    INBOX("Входящие"),
    SENT("Отправленные"),
    DRAFTS("Черновики"),
}

internal class MailState(
    client: DesktopApi,
    val session: ClientSession,
    private val scope: CoroutineScope,
    private val logout: () -> Unit,
) {
    val api = client.mail(session)
    private val directory = client.chat(session)
    val mailbox = Mailbox()
    var contacts by mutableStateOf(emptyList<Contact>())
        private set
    var inbox by mutableStateOf(emptyList<Letter>())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun reload() = run {
        contacts = directory.contacts()
        inbox = api.mail(false)
        mailbox.outbox = api.mail(true)
    }

    suspend fun refreshInbox() {
        if (busy) return
        val previous = inbox
        try {
            val fresh = api.mail(false)
            if (!busy && inbox === previous) inbox = fresh
        } catch (issue: ProjectFailure) {
            if (issue.expired) logout()
        } catch (_: IOException) {
            // Сохраняем последний счётчик до следующей синхронизации.
        }
    }

    fun openLetter(id: Long) = run {
        mailbox.select(mailbox.folder)
        val item = api.letter(id)
        contacts = directory.contacts()
        mailbox.show(item, session.user.id)
        inbox = inbox.map { if (it.id == id) item else it }
    }

    fun sendLetter(item: LetterEditor) = run { mailbox.send(api, item, session.user.id) }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (issue: ProjectFailure) {
                ensureActive()
                if (issue.expired) logout() else error = issue.reason
            } catch (issue: ChatFailure) {
                ensureActive()
                if (issue.expired) logout() else error = issue.message
            } catch (_: IOException) {
                error = "Не удалось связаться с сервером. Повторите попытку."
            } finally {
                busy = false
            }
        }
    }
}

internal class LetterEditor(initial: MailDraft) {
    var draft by mutableStateOf(initial)
    val empty: Boolean
        get() = draft.recipients.isEmpty() && draft.subject.isBlank() && draft.body.isBlank() && draft.files.isEmpty()
}

internal class Mailbox {
    private val saved = mutableStateListOf<LetterEditor>()
    val drafts get() = saved.filterNot { it.empty }
    var folder by mutableStateOf(MailFolder.INBOX)
        private set
    var letter by mutableStateOf<Letter?>(null)
        private set
    var editor by mutableStateOf<LetterEditor?>(null)
        private set
    var outbox by mutableStateOf(emptyList<Letter>())

    fun select(next: MailFolder) {
        saved.removeAll { it.empty }
        folder = next
        editor = null
        letter = null
    }

    fun compose(initial: MailDraft = MailDraft(emptySet(), "", "", emptyList())) {
        val next = LetterEditor(initial)
        saved.removeAll { it.empty }
        saved.add(0, next)
        editor = next
    }

    fun resume(item: LetterEditor) {
        select(MailFolder.DRAFTS)
        editor = item
    }

    fun discard(item: LetterEditor) {
        saved.remove(item)
        if (editor == item) editor = null
    }

    fun show(item: Letter, me: Long) {
        select(if (item.sender.id == me) MailFolder.SENT else MailFolder.INBOX)
        letter = item
    }

    suspend fun send(api: MailApi, item: LetterEditor, me: Long) {
        val message = api.post(item.draft)
        discard(item)
        outbox = listOf(message) + outbox.filterNot { it.id == message.id }
        show(message, me)
    }
}
