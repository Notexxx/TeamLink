package ru.teamlink.client

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus
import java.util.UUID

class NoticeTest {
    @Test
    fun `a saved assignment cannot open a project with an outdated role`() = runBlocking {
        val client = TestApiClient()
        val admin = ClientSession(CurrentUser(3, "Администратор", Role.ADMIN), "", "admin@teamlink.test")
        val manager = ClientSession(CurrentUser(1, "Менеджер", Role.MANAGER), "", "manager@teamlink.test")
        val member = ClientSession(CurrentUser(2, "Исполнитель", Role.EXECUTOR), "", "executor@teamlink.test")
        val projects = client.projects(manager)
        val project = projects.create(CreateProjectRequest("Смена роли", ""))
        projects.setMember(project.id, member.user.id, true)
        val target = client.notices.list(member).single().target
        client.admin(admin).change(member.user.id, UpdateUserRequest(role = Role.MANAGER))
        var signedOut = false
        val hub = SearchHub(client, member, { signedOut = true }, { error("Нет доступа") }) { error("Чужая роль") }
        hub.load { hub.resolve(target) }
        assertTrue(signedOut)
    }

    @Test
    fun `transfer opens the assigned project for the new manager without changing read positions`() = runBlocking {
        val client = TestApiClient()
        val admin = ClientSession(CurrentUser(3, "Администратор", Role.ADMIN), "", "admin@teamlink.test")
        val next = ClientSession(CurrentUser(8, "Иван Иванов", Role.MANAGER), "", "ivanov@teamlink.test")
        val executor = ClientSession(CurrentUser(2, "Исполнитель", Role.EXECUTOR), "", "executor@teamlink.test")
        val before = client.myProjects(executor)
        client.admin(admin).transfer(1, next.user.id)
        val notice = client.notices.list(next).single()
        assertEquals(NotificationType.PROJECT_ASSIGNED, notice.type)
        val opened = mutableListOf<Long>()
        val hub = SearchHub(client, next, {}, { opened += it.id }) { error("Неверный переход") }
        hub.resolve(notice.target)
        assertEquals(listOf(1L), opened)
        assertEquals(next.user.id, client.projects(next).list().single { it.id == 1L }.ownerId)
        assertEquals(before.map { it.unreadCommentCount }, client.myProjects(executor).map { it.unreadCommentCount })
    }

    @Test
    fun `project assignment opens an empty project and verifies access on every visit`() = runBlocking {
        val client = TestApiClient()
        val manager = ClientSession(CurrentUser(1, "Менеджер", Role.MANAGER), "", "manager@teamlink.test")
        val user = CurrentUser(2, "Исполнитель", Role.EXECUTOR)
        val member = ClientSession(user, "", "executor@teamlink.test")
        val projects = client.projects(manager)
        val created = projects.create(CreateProjectRequest("Пустой проект", ""))
        projects.setMember(created.id, user.id, true)
        val target = client.notices.list(member).single().target
        val opened = mutableListOf<Long>()
        val hub = SearchHub(client, member, {}, { opened += it.id }) { error("Неверный переход") }
        hub.resolve(target)
        projects.setMember(created.id, user.id, false)
        assertThrows(ProjectFailure::class.java) { runBlocking { hub.resolve(target) } }
        assertEquals(listOf(created.id), opened)
    }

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
