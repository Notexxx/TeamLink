package ru.teamlink.server.discussions

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.projects.NewProjectData
import ru.teamlink.server.projects.UpdateProjectData
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.EditComment
import ru.teamlink.shared.dto.FILE_LIMIT
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class DiscussionServiceTest {
    @Test
    fun `owner creates and updates custom category while duplicates and standard edits fail`() {
        val env = TestEnv()

        val initial = env.categories.listCategories(env.executor, env.projectId)
        assertEquals(STANDARD_CATEGORIES_COUNT, initial.size)

        val created = env.categories.createCategory(env.owner, env.projectId, CategoryChange("  Дизайн  ", "#166B60"))
        assertEquals("Дизайн", created.name)
        assertEquals(env.projectId, created.projectId)

        assertThrows(ConflictException::class.java) {
            env.categories.createCategory(env.owner, env.projectId, CategoryChange("дизайн", "#112233"))
        }
        assertThrows(ConflictException::class.java) {
            env.categories.createCategory(env.owner, env.projectId, CategoryChange("задача", "#112233"))
        }
        assertThrows(BadRequestException::class.java) {
            env.categories.createCategory(env.owner, env.projectId, CategoryChange("Фронт", "166B60"))
        }
        assertThrows(ForbiddenException::class.java) {
            env.categories.createCategory(env.executor, env.projectId, CategoryChange("Своя", "#112233"))
        }
        assertThrows(BadRequestException::class.java) {
            env.categories.updateCategory(env.owner, initial.first().id, CategoryChange("Переименовано", "#112233"))
        }

        val updated = env.categories.updateCategory(env.admin, created.id, CategoryChange("Интерфейс", "#224466"))
        assertEquals("Интерфейс", updated.name)
        assertEquals("#224466", updated.color)
    }

    @Test
    fun `member creates topic, filters list, and owner updates status and category`() = runBlocking {
        val env = TestEnv()
        val otherProject = env.projectRepo.create(NewProjectData("Чужой", "", env.owner.id))
        val foreignCategory = env.categories.createCategory(
            env.owner,
            otherProject.id,
            CategoryChange("Только для чужого", "#123456"),
        )

        assertThrows(BadRequestException::class.java) {
            runBlocking {
                env.topics.createTopic(env.executor, env.projectId, TopicDraft("Тема", "Описание", foreignCategory.id))
            }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking {
                env.topics.createTopic(env.executor, env.projectId, TopicDraft("   ", "Описание", 1L))
            }
        }

        val created = env.topics.createTopic(env.executor, env.projectId, TopicDraft("  Макет  ", "Текст", 1L))
        assertEquals("Макет", created.title)
        assertEquals(TopicStatus.OPEN, created.status)
        assertEquals(env.executor.id, created.author.id)

        assertThrows(ForbiddenException::class.java) {
            runBlocking {
                env.topics.updateTopic(env.executor, created.id, TopicChange(status = TopicStatus.CLOSED))
            }
        }

        val unchanged = env.topics.updateTopic(env.owner, created.id, TopicChange())
        assertEquals(created.title, unchanged.title)

        val closed = env.topics.updateTopic(
            env.owner,
            created.id,
            TopicChange(title = "Макет готов", categoryId = 2L, status = TopicStatus.CLOSED),
        )
        assertEquals(TopicStatus.CLOSED, closed.status)
        assertEquals(2L, closed.categoryId)

        val closedList = env.topics.listTopics(env.executor, env.projectId, TopicFilter(status = TopicStatus.CLOSED))
        assertEquals(1, closedList.size)
        val openList = env.topics.listTopics(env.executor, env.projectId, TopicFilter(status = TopicStatus.OPEN))
        assertEquals(0, openList.size)
        val byCategory = env.topics.listTopics(env.executor, env.projectId, TopicFilter(categoryId = 2L))
        assertEquals(1, byCategory.size)
    }

    @Test
    fun `comments enforce author edit rights, attachment ownership, and topic activity`() = runBlocking {
        val env = TestEnv()
        val topic = env.topics.createTopic(env.owner, env.projectId, TopicDraft("Обсуждение", "Старт", 1L))
        val ownFile = env.commentRepo.seedPendingAttachment(env.executor.id, "план.pdf", SAMPLE_FILE_SIZE)
        val foreignFile = env.commentRepo.seedPendingAttachment(env.owner.id, "чужой.txt", SAMPLE_FILE_SIZE)

        assertThrows(BadRequestException::class.java) {
            runBlocking {
                env.comments.addComment(env.executor, topic.id, AddComment("С чужим файлом", listOf(foreignFile.id)))
            }
        }
        assertThrows(BadRequestException::class.java) {
            val tooMany = (1L..(FILE_LIMIT + 1)).toList()
            runBlocking {
                env.comments.addComment(env.executor, topic.id, AddComment("Много файлов", tooMany))
            }
        }

        env.clock.advance(Duration.ofMinutes(FIVE_MINUTES))
        val comment = env.comments.addComment(env.executor, topic.id, AddComment("  Готово  ", listOf(ownFile.id)))
        assertEquals("Готово", comment.body)
        assertEquals(listOf("план.pdf"), comment.files.map { it.name })

        val refreshedTopic = env.topics.listTopics(env.owner, env.projectId).single()
        assertTrue(refreshedTopic.lastActivityAt > topic.lastActivityAt)

        assertThrows(BadRequestException::class.java) {
            runBlocking {
                env.comments.addComment(env.executor, topic.id, AddComment("Повторная привязка", listOf(ownFile.id)))
            }
        }
        assertThrows(ForbiddenException::class.java) {
            env.comments.editComment(env.owner, comment.id, EditComment("Чужое редактирование"))
        }

        env.clock.advance(Duration.ofMinutes(FIVE_MINUTES))
        val edited = env.comments.editComment(env.executor, comment.id, EditComment("Готово к проверке"))
        assertEquals("Готово к проверке", edited.body)
        assertNotNull(edited.editedAt)
        assertEquals(listOf("план.pdf"), edited.files.map { it.name })
    }

    @Test
    fun `closed topic, archived project, and removed member block writes`() = runBlocking {
        val env = TestEnv()
        val topic = env.topics.createTopic(env.owner, env.projectId, TopicDraft("Задача", "Детали", 1L))
        val comment = env.comments.addComment(env.executor, topic.id, AddComment("Первый ответ", emptyList()))

        env.topics.updateTopic(env.owner, topic.id, TopicChange(status = TopicStatus.CLOSED))
        assertThrows(BadRequestException::class.java) {
            runBlocking { env.comments.addComment(env.executor, topic.id, AddComment("В закрытую", emptyList())) }
        }
        assertThrows(BadRequestException::class.java) {
            env.comments.editComment(env.executor, comment.id, EditComment("Правка в закрытой"))
        }

        env.topics.updateTopic(env.owner, topic.id, TopicChange(status = TopicStatus.OPEN))
        env.projectRepo.removeMember(env.projectId, env.executor.id)
        assertThrows(ForbiddenException::class.java) {
            env.comments.listComments(env.executor, topic.id)
        }
        assertThrows(ForbiddenException::class.java) {
            env.comments.editComment(env.executor, comment.id, EditComment("После исключения"))
        }

        env.projectRepo.update(env.projectId, UpdateProjectData(isArchived = true))
        assertThrows(BadRequestException::class.java) {
            env.categories.createCategory(env.owner, env.projectId, CategoryChange("Архивная", "#112233"))
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { env.topics.createTopic(env.owner, env.projectId, TopicDraft("В архиве", "", 1L)) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { env.topics.updateTopic(env.owner, topic.id, TopicChange(title = "В архиве")) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { env.comments.addComment(env.owner, topic.id, AddComment("В архиве", emptyList())) }
        }
        assertEquals(1, env.comments.listComments(env.owner, topic.id).size)
    }

    private class MutableClock(private var current: Instant) : Clock() {
        fun advance(duration: Duration) {
            current = current.plus(duration)
        }

        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant(): Instant = current
    }

    private class TestEnv {
        val clock = MutableClock(Instant.parse("2026-12-18T08:00:00Z"))
        val userRepo = InMemoryUserRepository()
        val projectRepo = InMemoryProjectRepository(userRepo, clock)
        val categoryRepo = InMemoryCategoryRepository()
        val commentRepo = InMemoryCommentRepository(userRepo, clock)
        val topicRepo = InMemoryTopicRepository(userRepo, clock, commentRepo::latestActivityForTopic)

        val admin: AuthenticatedUser
        val owner: AuthenticatedUser
        val executor: AuthenticatedUser
        val projectId: Long

        val categories: CategoryService
        val topics: TopicService
        val comments: CommentService

        init {
            val adminRec = userRepo.create(NewUserData("admin@test", "Админ", "hash", Role.ADMIN))
            val ownerRec = userRepo.create(NewUserData("owner@test", "Менеджер", "hash", Role.MANAGER))
            val execRec = userRepo.create(NewUserData("exec@test", "Исполнитель", "hash", Role.EXECUTOR))

            admin = AuthenticatedUser(adminRec.id, adminRec.email, adminRec.role)
            owner = AuthenticatedUser(ownerRec.id, ownerRec.email, ownerRec.role)
            executor = AuthenticatedUser(execRec.id, execRec.email, execRec.role)

            val project = projectRepo.create(NewProjectData("Основной", "Описание", owner.id))
            projectRepo.addMember(project.id, executor.id)
            projectId = project.id

            val guard = DiscussionGuard(projectRepo, topicRepo, AccessPolicy())
            categories = CategoryService(categoryRepo, guard)
            topics = TopicService(topicRepo, categoryRepo, guard)
            comments = CommentService(commentRepo, guard, clock)
        }
    }

    private companion object {
        const val STANDARD_CATEGORIES_COUNT = 4
        const val SAMPLE_FILE_SIZE = 1024L
        const val FIVE_MINUTES = 5L
    }
}
