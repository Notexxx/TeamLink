package ru.teamlink.client

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.teamlink.shared.dto.CurrentUser
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus

class CommentsTest {
    private val client = TestApiClient()
    private val owner = ClientSession(CurrentUser(1, "Менеджер", Role.MANAGER), "", "manager@teamlink.test")
    private val member = ClientSession(CurrentUser(2, "Исполнитель", Role.EXECUTOR), "", "executor@teamlink.test")
    private val manager = client.topics(owner)
    private val api = client.topics(member).comments

    @Test
    fun `sample counters belong to the designated executor and new replies are counted per reader`() = runBlocking {
        val other = ClientSession(CurrentUser(4, "Мария Орлова", Role.EXECUTOR), "", "orlova@teamlink.test")
        val topic = manager.list(1)[1]
        suspend fun counts(reader: ClientSession) = client.myProjects(reader).map { it.unreadCommentCount }
        assertEquals(listOf(0, 0, 0), counts(other))
        assertEquals(listOf(3, 1, 0), counts(member))
        val reply = manager.comments.add(topic.id, "Новый комментарий", emptyList())
        assertEquals(listOf(1, 0, 0), counts(other))
        client.topics(other).comments.markRead(topic.id, reply.id)
        assertEquals(listOf(0, 0, 0), counts(other))
        assertEquals(listOf(4, 1, 0), counts(member))
    }

    @Test
    fun `reading a discussion excludes background lookups and protects later comments`() = runBlocking {
        val topic = manager.list(1)[1]
        suspend fun count() = client.myProjects(member).first().unreadCommentCount
        val rows = api.list(topic.id)
        assertEquals(3, count())
        val newer = manager.comments.add(topic.id, "Ещё одно сообщение", emptyList())
        api.markRead(topic.id, rows.last().id)
        assertEquals(1, count())
        api.markRead(topic.id, newer.id)
        api.markRead(topic.id, rows.first().id)
        api.add(topic.id, "Ответ", emptyList())
        assertEquals(0, count())
        assertEquals(1, client.myProjects(owner).first().unreadCommentCount)
        assertEquals(1, client.myProjects(member)[1].unreadCommentCount)
    }

    @Test
    fun `removal revokes access to comments and attachments without deleting history`() = runBlocking {
        val projects = client.projects(owner)
        val topic = manager.list(1).first()
        val row = api.add(topic.id, "Файл", listOf(PendingFile("план.txt", "Текст".toByteArray())))
        val file = row.files.single()
        projects.setMember(1, member.user.id, false)
        assertThrows(ProjectFailure::class.java) { runBlocking { api.list(topic.id) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.add(topic.id, "Текст", emptyList()) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.edit(row.id, "Правка") } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.attachments.preview(file) } }
        assertEquals(row, manager.comments.list(topic.id).single())
        projects.setMember(1, member.user.id, true)
        assertEquals("Текст", api.attachments.preview(file))
    }

    @Test
    fun `blank replies and too many files are rejected before saving`() = runBlocking {
        val topic = manager.list(1).first()
        val files = List(FILE_LIMIT + 1) { PendingFile("файл$it.txt", "Данные".toByteArray()) }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.add(topic.id, "  ", files.take(1)) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.add(topic.id, "Текст", files) } }
        assertEquals(0, api.list(topic.id).size)
        val saved = api.add(topic.id, "Текст", files.take(FILE_LIMIT))
        assertEquals(FILE_LIMIT, saved.files.size)
    }

    @Test
    fun `author can edit with files preserved and closed discussions are read only`() = runBlocking {
        val topic = manager.list(1).first()
        val files = listOf(PendingFile("план.txt", "Макет".toByteArray()))
        val row = api.add(topic.id, "Готово", files)
        val edited = api.edit(row.id, "Готово к проверке")
        assertNotNull(edited.editedAt)
        assertEquals(edited, manager.comments.list(topic.id).single())
        assertEquals("Макет", manager.comments.attachments.preview(edited.files.single()))
        assertThrows(ProjectFailure::class.java) { runBlocking { manager.comments.edit(row.id, "Чужой") } }
        manager.update(topic.id, TopicChange(status = TopicStatus.CLOSED))
        assertThrows(ProjectFailure::class.java) { runBlocking { api.add(topic.id, "Текст", emptyList()) } }
        assertThrows(ProjectFailure::class.java) { runBlocking { api.edit(row.id, "Правка") } }
        manager.update(topic.id, TopicChange(status = TopicStatus.OPEN))
        client.projects(owner).update(1, UpdateProjectRequest(isArchived = true))
        assertThrows(ProjectFailure::class.java) { runBlocking { api.add(topic.id, "Текст", files) } }
        assertEquals(listOf(edited), api.list(topic.id))
    }
}
