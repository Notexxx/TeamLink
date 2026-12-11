package teamlink.client

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DemoStoreTest {
    @TempDir
    lateinit var directory: Path

    private val manager = demoPeople.first { it.role == Role.MANAGER }
    private val executor = demoPeople.first { it.id == "executor" }
    private val designer = demoPeople.first { it.id == "designer" }
    private val admin = demoPeople.first { it.role == Role.ADMIN }

    @Test
    fun projectChangesAreVisibleToBothClientsAndMembershipIsEnforced() {
        val managerStore = DemoStore(directory)
        val workspaceStore = DemoStore(directory)
        val projectId = managerStore.addProject(manager, "TeamLink", "")
        managerStore.setMember(manager, projectId, executor.id, true)
        val task = TopicLabel(TopicCategory.TASK)
        val topicId = workspaceStore.addTopic(executor, projectId, "Тема", "", task)
        val file = Files.writeString(directory.resolve("example.txt"), "материалы")
        workspaceStore.addComment(executor, projectId, topicId, "Первое замечание", listOf(file))
        val comment = managerStore.read().project(projectId).topics.single().comments.single()
        workspaceStore.editComment(executor, projectId, topicId, comment.id, "Уточнение")
        assertFailsWith<IllegalArgumentException> {
            managerStore.editComment(manager, projectId, topicId, comment.id, "Чужая правка")
        }
        assertNotNull(managerStore.read().project(projectId).topics.single().comments.single().editedAt)

        managerStore.setTopicStatus(manager, projectId, topicId, true)
        assertFailsWith<IllegalArgumentException> {
            workspaceStore.addComment(executor, projectId, topicId, "Закрыто", emptyList())
        }

        val destination = Destination(Section.PROJECTS, projectId)
        val copy = directory.resolve("download.txt")
        workspaceStore.download(executor, destination, comment.files.single().id, copy)
        assertEquals("материалы", Files.readString(copy))
        managerStore.setMember(manager, projectId, executor.id, false)
        assertFailsWith<IllegalArgumentException> {
            workspaceStore.download(executor, destination, comment.files.single().id, copy)
        }
        assertEquals("Уточнение", managerStore.read().project(projectId).topics.single().comments.single().body)
    }

    @Test
    fun messagesDoNotDuplicateAndMailReadStateBelongsToEachRecipient() {
        val store = DemoStore(directory)
        repeat(2) { store.sendMessage(manager, executor.id, "duplicate-test", "Привет") }
        val message = store.read().messages.single { it.id == "duplicate-test" }
        assertFalse(message.read)
        store.readDialog(executor, manager.id)
        assertTrue(store.read().messages.first { it.id == message.id }.read)

        val file = Files.writeString(directory.resolve("letter.txt"), "текст")
        store.sendLetter(manager, setOf(executor.id, designer.id), "Письмо", "Текст", listOf(file))
        val letter = store.read().letters.last()
        store.readLetter(executor, letter.id)
        assertEquals(setOf(executor.id), store.read().letters.last().readBy)
        assertFailsWith<IllegalArgumentException> {
            store.download(admin, Destination(Section.INBOX, itemId = letter.id), letter.files.single().id,
                directory.resolve("unauthorized.txt"))
        }
        assertTrue(store.read().notices.any { it.userId == designer.id && it.destination.itemId == letter.id })
    }

    @Test
    fun oldProjectDataLoadsAndBlockedProfilesCannotWrite() {
        Files.writeString(directory.resolve("projects.json"),
            """{"projects":[{"id":"old","title":"Старый","description":"","ownerId":"manager","memberIds":["manager","executor"]}]}""")
        val store = DemoStore(directory)
        assertEquals("Старый", store.read().project("old").title)
        assertEquals(demoPeople, store.read().people)
        store.saveAccount(admin, executor.id, executor.name, executor.email, executor.role, active = false)
        assertFailsWith<IllegalArgumentException> {
            store.addTopic(executor, "old", "Тема", "", TopicLabel(TopicCategory.OTHER))
        }
        assertTrue(store.read().project("old").topics.isEmpty())
    }

    private fun DemoData.project(id: String) = projects.single { it.id == id }
}
