package ru.teamlink.server.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import ru.teamlink.server.config.DatabaseConfig
import java.sql.SQLException

class DatabaseFactory(config: DatabaseConfig) : AutoCloseable {
    private val dataSource: HikariDataSource = createDataSource(config)

    fun init() {
        Flyway
            .configure()
            .dataSource(dataSource)
            .load()
            .migrate()

        Database.connect(dataSource)
    }

    fun isHealthy(): Boolean = try {
        dataSource.connection.use { connection ->
            connection.isValid(HEALTH_TIMEOUT_SECONDS)
        }
    } catch (_: SQLException) {
        false
    }

    override fun close() {
        dataSource.close()
    }

    private fun createDataSource(config: DatabaseConfig): HikariDataSource {
        val hikariConfig = HikariConfig().apply {
            jdbcUrl = config.jdbcUrl
            driverClassName = POSTGRES_DRIVER
            username = config.user
            password = config.password
            maximumPoolSize = MAX_POOL_SIZE
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
            validate()
        }
        return HikariDataSource(hikariConfig)
    }

    companion object {
        private const val POSTGRES_DRIVER = "org.postgresql.Driver"
        private const val MAX_POOL_SIZE = 10
        private const val HEALTH_TIMEOUT_SECONDS = 2
    }
}
