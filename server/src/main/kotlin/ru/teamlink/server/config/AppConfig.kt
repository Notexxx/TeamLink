package ru.teamlink.server.config

data class DatabaseConfig(
    val host: String,
    val port: Int,
    val name: String,
    val user: String,
    val password: String,
) {
    val jdbcUrl: String
        get() = "jdbc:postgresql://$host:$port/$name"
}

data class AppConfig(
    val port: Int,
    val database: DatabaseConfig,
) {
    companion object {
        private const val DEFAULT_SERVER_PORT = 8080
        private const val DEFAULT_POSTGRES_PORT = 5433

        fun fromEnv(env: Map<String, String> = System.getenv()): AppConfig = AppConfig(
            port = env["SERVER_PORT"]?.toIntOrNull() ?: DEFAULT_SERVER_PORT,
            database = DatabaseConfig(
                host = env["POSTGRES_HOST"] ?: "localhost",
                port = env["POSTGRES_PORT"]?.toIntOrNull() ?: DEFAULT_POSTGRES_PORT,
                name = env["POSTGRES_DB"] ?: "teamlink",
                user = env["POSTGRES_USER"] ?: "teamlink",
                password = env["POSTGRES_PASSWORD"] ?: "teamlink_dev_password",
            ),
        )
    }
}
