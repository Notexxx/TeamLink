package teamlink.client

import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

enum class ClientKind(val title: String) {
    MANAGER("TeamLink Manager"),
    WORKSPACE("TeamLink Workspace"),
}

@Serializable
internal enum class Role(val label: String) {
    MANAGER("Менеджер"),
    EXECUTOR("Исполнитель"),
    ADMIN("Администратор"),
}

@Serializable
internal data class Person(
    val id: String,
    val name: String,
    val email: String,
    val role: Role,
    val active: Boolean = true,
    val position: String = "",
    val emailNotifications: Boolean = false,
)

@Serializable
internal data class ProjectCategory(val id: String, val name: String, val color: Long)

internal data class TopicLabel(val standard: TopicCategory, val custom: ProjectCategory? = null) {
    val name: String get() = custom?.name ?: standard.label
}

@Serializable
internal enum class TopicCategory(val label: String) {
    TASK("Задача"),
    BUG("Ошибка в системе"),
    QUESTION("Вопрос"),
    OTHER("Прочее"),
}

@Serializable
internal data class Attachment(val id: String, val name: String, val size: Int)

@Serializable
internal data class Comment(
    val id: String,
    val authorId: String,
    val body: String,
    val createdAt: String,
    val files: List<Attachment> = emptyList(),
    val editedAt: String? = null,
)

@Serializable
internal data class Topic(
    val id: String,
    val title: String,
    val body: String,
    val category: TopicCategory,
    val authorId: String,
    val createdAt: String,
    val closed: Boolean = false,
    val comments: List<Comment> = emptyList(),
    val customCategoryId: String? = null,
) {
    val lastActivity: String get() = comments.maxOfOrNull { Instant.parse(it.editedAt ?: it.createdAt) }?.toString() ?: createdAt
}

@Serializable
internal data class Project(
    val id: String,
    val title: String,
    val description: String,
    val ownerId: String,
    val memberIds: Set<String>,
    val archived: Boolean = false,
    val topics: List<Topic> = emptyList(),
    val categories: List<ProjectCategory> = emptyList(),
    val joinedAt: Map<String, String> = emptyMap(),
) {
    fun label(topic: Topic) = TopicLabel(topic.category, categories.find { it.id == topic.customCategoryId })
    fun labels() = TopicCategory.entries.map { TopicLabel(it) } +
        categories.map { TopicLabel(TopicCategory.OTHER, it) }
}

@Serializable
internal data class DirectMessage(
    val id: String,
    val senderId: String,
    val recipientId: String,
    val body: String,
    val sentAt: String,
    val read: Boolean = false,
) {
    fun inDialog(userId: String, contactId: String) =
        (senderId == userId && recipientId == contactId) || (recipientId == userId && senderId == contactId)
}

@Serializable
internal data class Letter(
    val id: String,
    val senderId: String,
    val recipients: Set<String>,
    val subject: String,
    val body: String,
    val sentAt: String,
    val files: List<Attachment> = emptyList(),
    val readBy: Set<String> = emptySet(),
) {
    fun visibleTo(userId: String) = senderId == userId || userId in recipients
}

@Serializable
internal data class Notice(
    val id: String,
    val userId: String,
    val title: String,
    val createdAt: String,
    val destination: Destination,
    val read: Boolean = false,
)

@Serializable
internal enum class Section(val label: String) {
    PROJECTS("Проекты"), CHAT("Диалоги"), INBOX("Входящие"), SENT("Отправленные"),
    SEARCH("Поиск"), ADMIN("Администрирование"),
}

@Serializable
internal data class Destination(
    val section: Section,
    val projectId: String? = null,
    val itemId: String? = null,
    val commentId: String? = null,
)

@Serializable
internal data class DemoSession(val userId: String, val expiresAt: Long)

@Serializable
internal data class DemoData(
    val projects: List<Project>,
    val people: List<Person> = demoPeople,
    val messages: List<DirectMessage> = emptyList(),
    val letters: List<Letter> = emptyList(),
    val notices: List<Notice> = emptyList(),
    val sessions: Map<String, DemoSession> = emptyMap(),
) {
    fun isOnline(userId: String): Boolean =
        sessions.values.any { it.userId == userId && it.expiresAt > System.currentTimeMillis() }
}

internal val demoPeople = listOf(
    Person("manager", "Елена Иванова", "ivanova@teamlink.test", Role.MANAGER),
    Person("executor", "Артём Красавин", "krasavin@teamlink.test", Role.EXECUTOR),
    Person("designer", "Анна Орлова", "orlova@teamlink.test", Role.EXECUTOR),
    Person("admin", "Владислав Солонин", "solonin@teamlink.test", Role.ADMIN),
)
internal fun DemoData.personName(id: String) = people.find { it.id == id }?.name ?: "Сотрудник"

internal fun DemoData.visibleProjects(kind: ClientKind, person: Person) = projects.filter {
    if (kind == ClientKind.MANAGER) it.ownerId == person.id else person.id in it.memberIds
}

internal fun newId(): String = UUID.randomUUID().toString()

internal fun initialData() = DemoData(
    messages = listOf(
        DirectMessage("demo-message", "manager", "executor", "Посмотри, пожалуйста, обсуждение входа в Safari.", "2026-12-10T09:10:00Z"),
    ),
    letters = listOf(
        Letter("demo-letter", "manager", setOf("executor", "designer"), "Материалы к обсуждению", "Коллеги, соберите замечания по обновлению сайта в темах проекта.", "2026-12-10T09:20:00Z"),
    ),
    notices = listOf(
        Notice("demo-notice", "executor", "Вы добавлены в проект «Сайт клиента»", "2026-12-10T08:00:00Z",
            Destination(Section.PROJECTS, "website")),
    ),
    projects = listOf(
        Project(
            id = "website",
            title = "Сайт клиента",
            description = "Обсуждения по обновлению клиентского сайта.",
            ownerId = "manager",
            memberIds = setOf("manager", "executor"),
            topics = listOf(
                Topic(
                    id = "safari",
                    title = "Не работает вход через Safari",
                    body = "После нажатия «Войти» форма остаётся на экране. Ошибка воспроизводится в Safari 17.",
                    category = TopicCategory.BUG,
                    authorId = "manager",
                    createdAt = Instant.parse("2026-12-10T09:00:00Z").toString(),
                    comments = listOf(
                        Comment(
                            id = "sample-comment",
                            authorId = "executor",
                            body = "Воспроизвёл ошибку в тестовом окружении. Проверяю настройки cookie.",
                            createdAt = Instant.parse("2026-12-10T09:30:00Z").toString(),
                        ),
                    ),
                ),
                Topic(
                    id = "homepage",
                    title = "Сверстать главную страницу",
                    body = "Проверить главную страницу на минимальной ширине окна и на большом экране.",
                    category = TopicCategory.TASK,
                    authorId = "manager",
                    createdAt = Instant.parse("2026-12-10T08:30:00Z").toString(),
                ),
            ),
        ),
    ),
)
