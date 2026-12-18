package ru.teamlink.client

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus
import java.util.UUID

class NoticeTest {
    @Test
    fun `notifications belong to the recipient and revoked projects disappear`() = runBlocking {
        val client = TestApiClient()
        val manager = ClientSession(CurrentUser(1, "Менеджер", Role.MANAGER), "", "manager@teamlink.test")
        val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        val member = ClientSession(user, "", "executor@teamlink.test")
        val topics = client.topics(manager)
        val created = topics.create(1, TopicDraft("Новая тема", "", 1))
        topics.comments.add(created.id, "Ответ", emptyList())
        topics.update(created.id, TopicChange(status = TopicStatus.CLOSED))
        client.mail(manager).post(MailDraft(setOf(2L), "Письмо", "Текст", emptyList()))
        val message = OutgoingMessage(2, "Текст", UUID.randomUUID().toString())
        repeat(2) { client.chat(manager).send(message) }
        val api = client.notices
        val rows = api.list(member)
        assertEquals(5, rows.size)
        assertTrue(api.list(manager).isEmpty())
        api.mark(manager, rows.map { it.id }.toSet())
        assertFalse(api.list(member).any { it.read })
        api.mark(member, setOf(rows.first().id))
        assertTrue(api.list(member).first().read)
        client.projects(manager).setMember(1, 2, false)
        assertEquals(2, api.list(member).size)
        client.projects(manager).setMember(1, 2, true)
        assertEquals(NotificationType.PROJECT_ASSIGNED, api.list(member).first().type)
    }
}
