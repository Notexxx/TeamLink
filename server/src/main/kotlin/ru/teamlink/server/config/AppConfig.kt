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

data class JwtConfig(
    val secret: String = DEFAULT_SECRET,
    val issuer: String = DEFAULT_ISSUER,
    val audience: String = DEFAULT_AUDIENCE,
    val realm: String = DEFAULT_REALM,
    val expiresInMinutes: Long = DEFAULT_EXPIRES_IN_MINUTES,
) {
    companion object {
        const val DEFAULT_SECRET = "dev_jwt_secret_change_me_min_32_chars_long"
        const val DEFAULT_ISSUER = "teamlink"
        const val DEFAULT_AUDIENCE = "teamlink-clients"
        const val DEFAULT_REALM = "TeamLink API"
        const val DEFAULT_EXPIRES_IN_MINUTES = 480L

        fun fromEnv(env: Map<String, String>): JwtConfig = JwtConfig(
            secret = env["JWT_SECRET"]?.takeIf { it.isNotBlank() } ?: DEFAULT_SECRET,
            issuer = env["JWT_ISSUER"]?.takeIf { it.isNotBlank() } ?: DEFAULT_ISSUER,
            audience = env["JWT_AUDIENCE"]?.takeIf { it.isNotBlank() } ?: DEFAULT_AUDIENCE,
            expiresInMinutes = env["JWT_EXPIRES_MINUTES"]?.toLongOrNull() ?: DEFAULT_EXPIRES_IN_MINUTES,
        )
    }
}

data class SmtpConfig(
    val enabled: Boolean = true,
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val username: String? = null,
    val password: String? = null,
    val startTls: Boolean = false,
    val fromAddress: String = DEFAULT_FROM,
    val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
) {
    override fun toString(): String =
        "SmtpConfig(enabled=$enabled, host=$host, port=$port, startTls=$startTls, fromAddress=$fromAddress)"

    companion object {
        const val DEFAULT_HOST = "localhost"
        const val DEFAULT_PORT = 1025
        const val DEFAULT_FROM = "noreply@teamlink.local"
        const val DEFAULT_TIMEOUT_MS = 5_000

        fun fromEnv(env: Map<String, String>): SmtpConfig = SmtpConfig(
            enabled = env["SMTP_ENABLED"]?.lowercase() != "false",
            host = env["SMTP_HOST"]?.takeIf { it.isNotBlank() } ?: DEFAULT_HOST,
            port = env["SMTP_PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
            username = env["SMTP_USER"]?.takeIf { it.isNotBlank() },
            password = env["SMTP_PASSWORD"]?.takeIf { it.isNotBlank() },
            startTls = env["SMTP_STARTTLS"]?.lowercase() == "true",
            fromAddress = env["SMTP_FROM"]?.takeIf { it.isNotBlank() } ?: DEFAULT_FROM,
            timeoutMs = env["SMTP_TIMEOUT_MS"]?.toIntOrNull() ?: DEFAULT_TIMEOUT_MS,
        )
    }
}

data class AppConfig(
    val port: Int,
    val database: DatabaseConfig,
    val jwt: JwtConfig = JwtConfig(),
    val smtp: SmtpConfig = SmtpConfig(),
    val seedDemoUsers: Boolean = true,
    val storageDir: String = DEFAULT_STORAGE_DIR,
) {
    companion object {
        const val DEFAULT_STORAGE_DIR = "uploads"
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
            jwt = JwtConfig.fromEnv(env),
            smtp = SmtpConfig.fromEnv(env),
            seedDemoUsers = env["SEED_DEMO_USERS"]?.lowercase() != "false",
            storageDir = env["FILES_STORAGE_DIR"]?.takeIf { it.isNotBlank() } ?: DEFAULT_STORAGE_DIR,
        )
    }
}
