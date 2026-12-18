package ru.teamlink.server.notifications

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.discussions.CommentService
import ru.teamlink.server.discussions.DiscussionGuard
import ru.teamlink.server.discussions.InMemoryCategoryRepository
import ru.teamlink.server.discussions.InMemoryCommentRepository
import ru.teamlink.server.discussions.InMemoryTopicRepository
import ru.teamlink.server.discussions.TopicService
import ru.teamlink.server.mail.InMemoryMailRepository
import ru.teamlink.server.mail.MailService
import ru.teamlink.server.messaging.InMemoryMessageRepository
import ru.teamlink.server.messaging.MessageService
import ru.teamlink.server.messaging.RealtimeEvent
import ru.teamlink.server.messaging.RealtimePublisher
import ru.teamlink.server.projects.InMemoryProjectRepository
import ru.teamlink.server.projects.ProjectService
import ru.teamlink.shared.dto.AddComment
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.MarkNotices
import ru.teamlink.shared.dto.OutgoingMessage
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SendLetter
import ru.teamlink.shared.dto.TopicChange
import ru.teamlink.shared.dto.TopicDraft
import ru.teamlink.shared.model.NotificationType
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class NotificationServiceTest {
    @Test
    fun `dispatch stores truncated notifications once per user and pushes WS event`() = runBlocking {
        val env = TestEnv()
        val longText = "А".repeat(NotificationService.MAX_TEXT_LENGTH + 50)
        val target = Destination(ResultKind.TOPIC, id = 10L, projectId = 1L, topicId = 10L)

        env.notifications.dispatch(
            recipientIds = listOf(env.executor.id, env.executor.id, 0L, -1L),
            type = NotificationType.TOPIC_CREATED,
            text = longText,
            target = target,
        )

        val stored = env.notificationRepo.findByUser(env.executor.id, NotificationService.MAX_LIST_LIMIT)
        assertEquals(1, stored.size)
        assertEquals(NotificationService.MAX_TEXT_LENGTH, stored.single().payload.text.length)
        assertEquals(
            listOf(
                env.executor.id to RealtimeEvent(
                    type = RealtimeEvent.NOTIFICATION_NEW,
                    notificationId = stored.single().id,
                ),
            ),
            env.publisher.events,
        )
    }

    @Test
    fun `markRead validates input and only updates own notifications`() = runBlocking {
        val env = TestEnv()
        val target = Destination(ResultKind.MAIL, id = 5L)
        env.notifications.dispatch(listOf(env.executor.id), NotificationType.MAIL_RECEIVED, "Письмо 1", target)
        env.notifications.dispatch(listOf(env.owner.id), NotificationType.MAIL_RECEIVED, "Письмо 2", target)

        val executorNotice = env.notifications.listNotifications(env.executor).single()
        val ownerNotice = env.notifications.listNotifications(env.owner).single()

        assertThrows(BadRequestException::class.java) {
            env.notifications.markRead(env.executor, MarkNotices(emptySet()))
        }
        assertThrows(BadRequestException::class.java) {
            env.notifications.markRead(env.executor, MarkNotices(setOf(0L)))
        }

        env.notifications.markRead(env.executor, MarkNotices(setOf(executorNotice.id, ownerNotice.id)))
        assertTrue(env.notifications.listNotifications(env.executor).single().read)
        assertFalse(env.notifications.listNotifications(env.owner).single().read)
    }

    @Test
    fun `all six domain events emit notifications and revoked project hides project notices`() = runBlocking {
        val env = TestEnv()
        val project = env.projects.createProject(env.owner, CreateProjectRequest("Портал", "Описание"))

        // 1. PROJECT_ASSIGNED (повторное добавление активного участника не дублирует уведомление)
        env.projects.addMember(env.owner, project.id, env.executor.id)
        env.projects.addMember(env.owner, project.id, env.executor.id)

        // 2. TOPIC_CREATED
        val topic = env.topics.createTopic(env.owner, project.id, TopicDraft("Запуск", "Текст", 1L))

        // 3. TOPIC_UPDATED (пустой PATCH молчит, закрытие шлёт уведомление)
        env.topics.updateTopic(env.owner, topic.id, TopicChange())
        env.topics.updateTopic(env.owner, topic.id, TopicChange(status = TopicStatus.CLOSED))
        env.topics.updateTopic(env.owner, topic.id, TopicChange(status = TopicStatus.OPEN))

        // 4. COMMENT_ADDED
        env.comments.addComment(env.owner, topic.id, AddComment("Уточнение", emptyList()))

        // 5. MESSAGE_RECEIVED (повтор СТ-09 не дублирует уведомление)
        val clientId = UUID.randomUUID().toString()
        env.messages.sendMessage(env.owner, OutgoingMessage(env.executor.id, "Привет", clientId))
        env.messages.sendMessage(env.owner, OutgoingMessage(env.executor.id, "Привет", clientId))

        // 6. MAIL_RECEIVED
        env.mail.sendLetter(env.owner, SendLetter(setOf(env.executor.id), "Счёт", "Проверьте", emptyList()))

        val allNotices = env.notifications.listNotifications(env.executor)
        assertEquals(
            listOf(
                NotificationType.MAIL_RECEIVED,
                NotificationType.MESSAGE_RECEIVED,
                NotificationType.COMMENT_ADDED,
                NotificationType.TOPIC_UPDATED,
                NotificationType.TOPIC_UPDATED,
                NotificationType.TOPIC_CREATED,
                NotificationType.PROJECT_ASSIGNED,
            ),
            allNotices.map { it.type },
        )
        assertTrue(allNotices.any { it.text.contains("закрыта") })
        assertTrue(allNotices.any { it.text.contains("открыта заново") })
        assertTrue(env.notifications.listNotifications(env.owner).isEmpty())

        // После исключения из проекта проектные уведомления скрыты, личные остаются
        env.projects.removeMember(env.owner, project.id, env.executor.id)
        val afterRevoke = env.notifications.listNotifications(env.executor)
        assertEquals(
            listOf(NotificationType.MAIL_RECEIVED, NotificationType.MESSAGE_RECEIVED),
            afterRevoke.map { it.type },
        )

        // Администратор видит проектные уведомления, если они ему адресованы
        val adminTarget = Destination(ResultKind.TOPIC, id = topic.id, projectId = project.id, topicId = topic.id)
        env.notifications.dispatch(listOf(env.admin.id), NotificationType.TOPIC_CREATED, "Для админа", adminTarget)
        assertEquals(1, env.notifications.listNotifications(env.admin).size)
    }

    private class RecordingPublisher : RealtimePublisher {
        val events = mutableListOf<Pair<Long, RealtimeEvent>>()
        override fun onlineUserIds(): Set<Long> = emptySet()
        override suspend fun notifyUser(userId: Long, event: RealtimeEvent) {
            events += userId to event
        }
    }

    private class TestEnv {
        private val clock = Clock.fixed(Instant.parse("2026-12-18T15:00:00Z"), ZoneOffset.UTC)
        private val users = InMemoryUserRepository()
        private val projectRepo = InMemoryProjectRepository(users, clock)
        private val categories = InMemoryCategoryRepository()
        private val commentsRepo = InMemoryCommentRepository(users, clock)
        private val topicsRepo = InMemoryTopicRepository(users, clock, commentsRepo::latestActivityForTopic)
        private val messageRepo = InMemoryMessageRepository()
        private val mailRepo = InMemoryMailRepository(users)

        val notificationRepo = InMemoryNotificationRepository()
        val publisher = RecordingPublisher()
        val notifications = NotificationService(notificationRepo, projectRepo, publisher, clock)

        val admin: AuthenticatedUser
        val owner: AuthenticatedUser
        val executor: AuthenticatedUser

        val projects: ProjectService
        val topics: TopicService
        val comments: CommentService
        val messages: MessageService
        val mail: MailService

        init {
            val adminRec = users.create(NewUserData("admin@test", "Админ", "hash", Role.ADMIN))
            val ownerRec = users.create(NewUserData("owner@test", "Менеджер", "hash", Role.MANAGER))
            val execRec = users.create(NewUserData("exec@test", "Исполнитель", "hash", Role.EXECUTOR))

            admin = AuthenticatedUser(adminRec.id, adminRec.email, adminRec.role)
            owner = AuthenticatedUser(ownerRec.id, ownerRec.email, ownerRec.role)
            executor = AuthenticatedUser(execRec.id, execRec.email, execRec.role)

            val policy = AccessPolicy()
            val guard = DiscussionGuard(projectRepo, topicsRepo, policy)
            projects = ProjectService(projectRepo, users, policy, notifications)
            topics = TopicService(topicsRepo, categories, guard, notifications)
            comments = CommentService(commentsRepo, guard, clock, notifications)
            messages = MessageService(messageRepo, users, publisher, clock, notifications)
            mail = MailService(mailRepo, users, publisher, clock = clock, notificationDispatcher = notifications)
        }
    }
}
