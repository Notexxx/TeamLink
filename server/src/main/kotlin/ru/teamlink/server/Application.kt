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
import ru.teamlink.server.projects.ExposedProjectRepository
import ru.teamlink.server.projects.ProjectRepository
import ru.teamlink.server.projects.ProjectService
import ru.teamlink.server.projects.projectRoutes
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.HealthResponse
import java.time.Clock

fun main() {
    val config = AppConfig.fromEnv()
    val databaseFactory = DatabaseFactory(config.database)
    databaseFactory.init()

    val userRepository = ExposedUserRepository()
    val projectRepository = ExposedProjectRepository()
    val passwordHasher = BcryptPasswordHasher()
    if (config.seedDemoUsers) {
        DevUserSeeder(userRepository, passwordHasher).seedIfEmpty()
    }

    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        monitor.subscribe(ApplicationStopped) {
            databaseFactory.close()
        }
        teamLinkModule(
            isDatabaseHealthy = databaseFactory::isHealthy,
            jwtConfig = config.jwt,
            userRepository = userRepository,
            projectRepository = projectRepository,
            passwordHasher = passwordHasher,
        )
    }.start(wait = true)
}

fun Application.teamLinkModule(
    isDatabaseHealthy: () -> Boolean = { true },
    jwtConfig: JwtConfig = JwtConfig(),
    userRepository: UserRepository = ExposedUserRepository(),
    projectRepository: ProjectRepository = ExposedProjectRepository(),
    passwordHasher: PasswordHasher = BcryptPasswordHasher(),
    clock: Clock = Clock.systemUTC(),
) {
    install(CallLogging)
    install(ContentNegotiation) {
        json(
            Json {
                prettyPrint = true
                ignoreUnknownKeys = true
            },
        )
    }
    configureStatusPages()

    val jwtService = JwtService(jwtConfig, clock)
    val accessPolicy = AccessPolicy()
    val authService = AuthService(userRepository, passwordHasher, jwtService, accessPolicy, clock)
    val userService = UserService(userRepository, passwordHasher, accessPolicy)
    val projectService = ProjectService(projectRepository, userRepository, accessPolicy)

    configureAuthentication(jwtService, userRepository)

    routing {
        get(ApiPaths.HEALTH) {
            val dbUp = isDatabaseHealthy()
            val status = if (dbUp) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable
            val body = HealthResponse(
                status = if (dbUp) "ok" else "degraded",
                database = if (dbUp) "up" else "down",
            )
            call.respond(status, body)
        }

        authRoutes(authService, userService)
        projectRoutes(projectService)
    }
}
