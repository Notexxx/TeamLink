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

    fun generateToken(user: AuthenticatedUser, tokenVersion: Int = 0): String {
        val now = Instant.now(clock)
        val expiresAt = now.plusSeconds(config.expiresInMinutes * SECONDS_PER_MINUTE)
        return JWT.create()
            .withIssuer(config.issuer)
            .withAudience(config.audience)
            .withSubject(user.id.toString())
            .withClaim(CLAIM_EMAIL, user.email)
            .withClaim(CLAIM_ROLE, user.role.name)
            .withClaim(CLAIM_VERSION, tokenVersion)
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

    fun extractTokenVersion(credential: JWTCredential): Int =
        credential.payload.getClaim(CLAIM_VERSION)?.asInt() ?: 0

    companion object {
        private const val CLAIM_EMAIL = "email"
        private const val CLAIM_ROLE = "role"
        private const val CLAIM_VERSION = "ver"
        private const val SECONDS_PER_MINUTE = 60L
    }
}
