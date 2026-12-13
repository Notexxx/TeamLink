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
import ru.teamlink.server.config.AppConfig
import ru.teamlink.server.db.DatabaseFactory
import ru.teamlink.shared.api.ApiPaths
import ru.teamlink.shared.dto.HealthResponse

fun main() {
    val config = AppConfig.fromEnv()
    val databaseFactory = DatabaseFactory(config.database)
    databaseFactory.init()

    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        monitor.subscribe(ApplicationStopped) {
            databaseFactory.close()
        }
        teamLinkModule(isDatabaseHealthy = databaseFactory::isHealthy)
    }.start(wait = true)
}

fun Application.teamLinkModule(isDatabaseHealthy: () -> Boolean = { true }) {
    install(CallLogging)
    install(ContentNegotiation) {
        json(
            Json {
                prettyPrint = true
                ignoreUnknownKeys = true
            },
        )
    }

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
    }
}
