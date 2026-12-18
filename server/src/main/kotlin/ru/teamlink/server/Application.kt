package ru.teamlink.server

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthService
import ru.teamlink.server.auth.BcryptPasswordHasher
import ru.teamlink.server.auth.DevUserSeeder
import ru.teamlink.server.auth.ExposedUserRepository
import ru.teamlink.server.auth.JwtService
import ru.teamlink.server.auth.PasswordHasher
import ru.teamlink.server.auth.UserRepository
import ru.teamlink.server.auth.UserService
import ru.teamlink.server.auth.authRoutes
import ru.teamlink.server.auth.configureAuthentication
import ru.teamlink.server.common.configureStatusPages
import ru.teamlink.server.config.AppConfig
import ru.teamlink.server.config.JwtConfig
import ru.teamlink.server.db.DatabaseFactory
import ru.teamlink.server.discussions.CategoryRepository
import ru.teamlink.server.discussions.CategoryService
import ru.teamlink.server.discussions.CommentRepository
import ru.teamlink.server.discussions.CommentService
import ru.teamlink.server.discussions.DiscussionGuard
import ru.teamlink.server.discussions.ExposedCategoryRepository
import ru.teamlink.server.discussions.ExposedCommentRepository
import ru.teamlink.server.discussions.ExposedTopicRepository
import ru.teamlink.server.discussions.TopicRepository
import ru.teamlink.server.discussions.TopicService
import ru.teamlink.server.discussions.discussionRoutes
import ru.teamlink.server.files.ExposedFileRepository
import ru.teamlink.server.files.FileRepository
import ru.teamlink.server.files.FileService
import ru.teamlink.server.files.FileStorage
import ru.teamlink.server.files.LocalFileStorage
import ru.teamlink.server.files.fileRoutes
import ru.teamlink.server.mail.AsyncEmailSender
import ru.teamlink.server.mail.EmailSender
import ru.teamlink.server.mail.ExposedMailRepository
import ru.teamlink.server.mail.MailRepository
import ru.teamlink.server.mail.MailService
import ru.teamlink.server.mail.NoOpEmailSender
import ru.teamlink.server.mail.SmtpEmailSender
import ru.teamlink.server.mail.mailRoutes
import ru.teamlink.server.messaging.ExposedMessageRepository
import ru.teamlink.server.messaging.MessageRepository
import ru.teamlink.server.messaging.MessageService
import ru.teamlink.server.messaging.RealtimeHub
import ru.teamlink.server.messaging.messageRoutes
import ru.teamlink.server.notifications.ExposedNotificationRepository
import ru.teamlink.server.notifications.NotificationRepository
import ru.teamlink.server.notifications.NotificationService
import ru.teamlink.server.notifications.notificationRoutes
import ru.teamlink.server.projects.ExposedProjectRepository
import ru.teamlink.server.projects.ProjectRepository
import ru.teamlink.server.projects.ProjectService
import ru.teamlink.server.projects.projectRoutes
import ru.teamlink.server.search.ExposedSearchRepository
import ru.teamlink.server.search.SearchRepository
import ru.teamlink.server.search.SearchService
import ru.teamlink.server.search.searchRoutes
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.HealthResponse
import java.nio.file.Path
import java.time.Clock
import kotlin.time.Duration.Companion.seconds

private const val WS_PING_PERIOD_SECONDS = 15L
private const val WS_TIMEOUT_SECONDS = 30L

data class DiscussionRepositories(
    val categories: CategoryRepository = ExposedCategoryRepository(),
    val topics: TopicRepository = ExposedTopicRepository(),
    val comments: CommentRepository = ExposedCommentRepository(),
)

data class FileDependencies(
    val repository: FileRepository = ExposedFileRepository(),
    val storage: FileStorage = LocalFileStorage(Path.of(AppConfig.DEFAULT_STORAGE_DIR)),
)

data class MessagingDependencies(
    val repository: MessageRepository = ExposedMessageRepository(),
    val realtimeHub: RealtimeHub = RealtimeHub(),
)

data class MailDependencies(
    val repository: MailRepository = ExposedMailRepository(),
    val emailSender: EmailSender = NoOpEmailSender,
)

data class ServerDependencies(
    val isDatabaseHealthy: () -> Boolean = { true },
    val jwtConfig: JwtConfig = JwtConfig(),
    val userRepository: UserRepository = ExposedUserRepository(),
    val projectRepository: ProjectRepository = ExposedProjectRepository(),
    val discussions: DiscussionRepositories = DiscussionRepositories(),
    val files: FileDependencies = FileDependencies(),
    val messaging: MessagingDependencies = MessagingDependencies(),
    val mail: MailDependencies = MailDependencies(),
    val searchRepository: SearchRepository = ExposedSearchRepository(),
    val notificationRepository: NotificationRepository = ExposedNotificationRepository(),
    val passwordHasher: PasswordHasher = BcryptPasswordHasher(),
    val clock: Clock = Clock.systemUTC(),
)

private class ServerServices(
    val auth: AuthService,
    val users: UserService,
    val projects: ProjectService,
    val categories: CategoryService,
    val topics: TopicService,
    val comments: CommentService,
    val files: FileService,
    val messages: MessageService,
    val mail: MailService,
    val search: SearchService,
    val notifications: NotificationService,
)

fun main() {
    val config = AppConfig.fromEnv()
    val databaseFactory = DatabaseFactory(config.database)
    databaseFactory.init()

    val userRepository = ExposedUserRepository()
    val passwordHasher = BcryptPasswordHasher()
    if (config.seedDemoUsers) {
        DevUserSeeder(userRepository, passwordHasher).seedIfEmpty()
    }

    val mailScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val emailSender: EmailSender = if (config.smtp.enabled) {
        AsyncEmailSender(SmtpEmailSender(config.smtp), mailScope)
    } else {
        NoOpEmailSender
    }

    val dependencies = ServerDependencies(
        isDatabaseHealthy = databaseFactory::isHealthy,
        jwtConfig = config.jwt,
        userRepository = userRepository,
        files = FileDependencies(
            repository = ExposedFileRepository(),
            storage = LocalFileStorage(Path.of(config.storageDir)),
        ),
        mail = MailDependencies(
            repository = ExposedMailRepository(),
            emailSender = emailSender,
        ),
        passwordHasher = passwordHasher,
    )

    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        monitor.subscribe(ApplicationStopped) {
            mailScope.cancel()
            databaseFactory.close()
        }
        teamLinkModule(dependencies)
    }.start(wait = true)
}

fun Application.teamLinkModule(dependencies: ServerDependencies = ServerDependencies()) {
    installCorePlugins()

    val jwtService = JwtService(dependencies.jwtConfig, dependencies.clock)
    val services = createServices(dependencies, jwtService)

    configureAuthentication(jwtService, dependencies.userRepository)

    routing {
        get(ApiPaths.HEALTH) {
            val dbUp = dependencies.isDatabaseHealthy()
            val status = if (dbUp) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable
            val body = HealthResponse(
                status = if (dbUp) "ok" else "degraded",
                database = if (dbUp) "up" else "down",
            )
            call.respond(status, body)
        }

        authRoutes(services.auth, services.users)
        projectRoutes(services.projects)
        discussionRoutes(services.categories, services.topics, services.comments)
        fileRoutes(services.files)
        messageRoutes(services.messages, dependencies.messaging.realtimeHub)
        mailRoutes(services.mail)
        searchRoutes(services.search)
        notificationRoutes(services.notifications)
    }
}

private fun createServices(dependencies: ServerDependencies, jwtService: JwtService): ServerServices {
    val accessPolicy = AccessPolicy()
    val realtimeHub = dependencies.messaging.realtimeHub
    val notifications = NotificationService(
        notificationRepository = dependencies.notificationRepository,
        projectRepository = dependencies.projectRepository,
        realtimePublisher = realtimeHub,
        clock = dependencies.clock,
    )
    val discussions = createDiscussionServices(dependencies, accessPolicy, notifications)
    val communication = createCommunicationServices(dependencies, realtimeHub, notifications)
    return ServerServices(
        auth = AuthService(
            userRepository = dependencies.userRepository,
            passwordHasher = dependencies.passwordHasher,
            jwtService = jwtService,
            accessPolicy = accessPolicy,
            clock = dependencies.clock,
            onSessionRevoked = realtimeHub::disconnectUser,
        ),
        users = UserService(
            userRepository = dependencies.userRepository,
            passwordHasher = dependencies.passwordHasher,
            accessPolicy = accessPolicy,
            onlineUserIds = realtimeHub::onlineUserIds,
            unreadCountsBySender = dependencies.messaging.repository::countUnreadBySender,
            onUserDeactivated = realtimeHub::disconnectUser,
            hasOwnedProjects = dependencies.projectRepository::existsOwnedBy,
        ),
        projects = ProjectService(
            projectRepository = dependencies.projectRepository,
            userRepository = dependencies.userRepository,
            accessPolicy = accessPolicy,
            notificationDispatcher = notifications,
            unreadCommentCounts = dependencies.discussions.comments::countUnreadByProject,
        ),
        categories = discussions.categories,
        topics = discussions.topics,
        comments = discussions.comments,
        files = FileService(
            fileRepository = dependencies.files.repository,
            fileStorage = dependencies.files.storage,
            projectRepository = dependencies.projectRepository,
            accessPolicy = accessPolicy,
        ),
        messages = communication.messages,
        mail = communication.mail,
        search = SearchService(dependencies.searchRepository),
        notifications = notifications,
    )
}

private data class DiscussionServices(
    val categories: CategoryService,
    val topics: TopicService,
    val comments: CommentService,
)

private data class CommunicationServices(
    val messages: MessageService,
    val mail: MailService,
)

private fun createDiscussionServices(
    dependencies: ServerDependencies,
    accessPolicy: AccessPolicy,
    notifications: NotificationService,
): DiscussionServices {
    val guard = DiscussionGuard(
        projectRepository = dependencies.projectRepository,
        topicRepository = dependencies.discussions.topics,
        accessPolicy = accessPolicy,
    )
    return DiscussionServices(
        categories = CategoryService(dependencies.discussions.categories, guard),
        topics = TopicService(
            topicRepository = dependencies.discussions.topics,
            categoryRepository = dependencies.discussions.categories,
            guard = guard,
            notificationDispatcher = notifications,
        ),
        comments = CommentService(
            commentRepository = dependencies.discussions.comments,
            guard = guard,
            clock = dependencies.clock,
            notificationDispatcher = notifications,
        ),
    )
}

private fun createCommunicationServices(
    dependencies: ServerDependencies,
    realtimeHub: RealtimeHub,
    notifications: NotificationService,
): CommunicationServices = CommunicationServices(
    messages = MessageService(
        messageRepository = dependencies.messaging.repository,
        userRepository = dependencies.userRepository,
        realtimePublisher = realtimeHub,
        clock = dependencies.clock,
        notificationDispatcher = notifications,
    ),
    mail = MailService(
        mailRepository = dependencies.mail.repository,
        userRepository = dependencies.userRepository,
        realtimePublisher = realtimeHub,
        emailSender = dependencies.mail.emailSender,
        clock = dependencies.clock,
        notificationDispatcher = notifications,
    ),
)

private fun Application.installCorePlugins() {
    install(CallLogging)
    install(ContentNegotiation) {
        json(
            Json {
                prettyPrint = true
                ignoreUnknownKeys = true
            },
        )
    }
    install(WebSockets) {
        pingPeriod = WS_PING_PERIOD_SECONDS.seconds
        timeout = WS_TIMEOUT_SECONDS.seconds
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }
    configureStatusPages()
}
