package ru.teamlink.executor

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.teamlink.client.CommentApi
import ru.teamlink.client.FileApi
import ru.teamlink.client.PendingFile
import ru.teamlink.client.ProjectFailure
import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.Topic
import ru.teamlink.shared.dto.TopicAuthor
import ru.teamlink.shared.model.TopicStatus
import kotlin.time.Instant

class MaterialBrowserTest {
    private val author = TopicAuthor(1, "Анна")
    private val date = Instant.fromEpochSeconds(1)
    private val topic = Topic(1, 1, "Новый макет", "", author, TopicStatus.OPEN, date)

    @Test
    fun `filters files by extension title or author and preserves the source`() {
        val row = ProjectFile(topic, Comment(1, author, "", date), Attachment(1, "план.pdf", 1))
        val image = row.copy(file = Attachment(2, "эскиз.PNG", 2))
        val browser = MaterialBrowser()
        val files = listOf(row, image)
        browser.update(" анна ", "PNG")
        assertEquals(listOf(image), browser.visible(files))
        browser.update("макет", null, FileOrder.SIZE)
        assertEquals(listOf(image, row), browser.visible(files))
        browser.update("ПЛАН")
        assertEquals(row.comment.id, browser.visible(files).single().comment.id)
    }

    @Test
    fun `project files include closed topics and keep same names from distinct comments`() = runBlocking {
        val closed = topic.copy(id = 2, title = "Прототип", status = TopicStatus.CLOSED)
        val files = history.projectFiles(listOf(topic, closed))
        val browser = MaterialBrowser()
        assertEquals(listOf(2L, 1L), browser.visible(files).map { it.comment.id })
        browser.update("прототип")
        val source = browser.visible(files).single()
        assertEquals(closed, source.topic)
        assertEquals(2L, source.file.id)
        assertEquals("план.txt", source.file.name)
        assertEquals(emptyList<ProjectFile>(), history.projectFiles(emptyList()))
    }

    @Test
    fun `denied topics fail the load instead of showing an incomplete list`() {
        assertThrows(ProjectFailure::class.java) {
            runBlocking { history.projectFiles(listOf(topic, topic.copy(id = 3))) }
        }
    }

    private val history = object : CommentApi {
        override val attachments: FileApi get() = error("Достаточно метаданных файлов")

        override suspend fun list(topicId: Long): List<Comment> {
            if (topicId == 3L) throw ProjectFailure("Нет доступа")
            val file = Attachment(topicId, "план.txt", 1)
            return listOf(Comment(topicId, author, "", Instant.fromEpochSeconds(topicId), files = listOf(file)))
        }

        override suspend fun add(topicId: Long, body: String, files: List<PendingFile>): Comment = error("Запись")

        override suspend fun edit(id: Long, body: String): Comment = error("Правка")

        override suspend fun markRead(topicId: Long, through: Long) =
            error("Просмотр файлов не отмечает тему прочитанной")
    }
}
