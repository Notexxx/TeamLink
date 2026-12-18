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
    }
}

data class AppConfig(
    val port: Int,
    val database: DatabaseConfig,
    val jwt: JwtConfig = JwtConfig(),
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
            jwt = JwtConfig(
                secret = env["JWT_SECRET"]?.takeIf { it.isNotBlank() } ?: JwtConfig.DEFAULT_SECRET,
                issuer = env["JWT_ISSUER"]?.takeIf { it.isNotBlank() } ?: JwtConfig.DEFAULT_ISSUER,
                audience = env["JWT_AUDIENCE"]?.takeIf { it.isNotBlank() } ?: JwtConfig.DEFAULT_AUDIENCE,
                expiresInMinutes = env["JWT_EXPIRES_MINUTES"]?.toLongOrNull()
                    ?: JwtConfig.DEFAULT_EXPIRES_IN_MINUTES,
            ),
            seedDemoUsers = env["SEED_DEMO_USERS"]?.lowercase() != "false",
            storageDir = env["FILES_STORAGE_DIR"]?.takeIf { it.isNotBlank() } ?: DEFAULT_STORAGE_DIR,
        )
    }
}
