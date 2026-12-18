package ru.teamlink.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.server.auth.jwt.JWTCredential
import ru.teamlink.server.config.JwtConfig
import java.time.Clock
import java.time.Instant

class JwtService(
    private val config: JwtConfig,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val algorithm: Algorithm = Algorithm.HMAC256(config.secret)

    val realm: String
        get() = config.realm

    fun generateToken(user: AuthenticatedUser): String {
        val now = Instant.now(clock)
        val expiresAt = now.plusSeconds(config.expiresInMinutes * SECONDS_PER_MINUTE)
        return JWT.create()
            .withIssuer(config.issuer)
            .withAudience(config.audience)
            .withSubject(user.id.toString())
            .withClaim(CLAIM_EMAIL, user.email)
            .withClaim(CLAIM_ROLE, user.role.name)
            .withIssuedAt(now)
            .withExpiresAt(expiresAt)
            .sign(algorithm)
    }

    fun buildVerifier(): JWTVerifier = (
        JWT
            .require(algorithm)
            .withIssuer(config.issuer)
            .withAudience(config.audience) as JWTVerifier.BaseVerification
        ).build(clock)

    fun extractUserId(credential: JWTCredential): Long? =
        credential.payload.subject?.toLongOrNull()

    companion object {
        private const val CLAIM_EMAIL = "email"
        private const val CLAIM_ROLE = "role"
        private const val SECONDS_PER_MINUTE = 60L
    }
}
