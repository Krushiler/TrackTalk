package top.krushiler.tracktalk.feature.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.JWTVerifier
import com.auth0.jwt.interfaces.Payload
import io.ktor.http.HttpStatusCode
import java.util.Date
import top.krushiler.tracktalk.config.AppConfig
import top.krushiler.tracktalk.http.ApiException

internal class TokenService(config: AppConfig) {
    private val algorithm = Algorithm.HMAC256(config.jwtSecret)
    val verifier: JWTVerifier = JWT.require(algorithm).build()
    private val accessExpireMillis = config.jwtExpireMinutes * 60_000
    private val refreshExpireMillis = config.jwtRefreshExpireMinutes * 60_000

    fun createAccess(login: String, userId: Long): String =
        sign(login, userId, ACCESS, accessExpireMillis)

    fun createRefresh(login: String, userId: Long): String =
        sign(login, userId, REFRESH, refreshExpireMillis)

    fun isAccessToken(payload: Payload): Boolean =
        payload.getClaim("user_id").asLong() != null && isAccessTokenUse(payload)

    fun userId(token: String): Long = verified(token).let { payload ->
        if (!isAccessToken(payload)) invalidToken()
        requireNotNull(payload.getClaim("user_id").asLong())
    }

    fun refreshUserId(token: String): Long = verified(token).let { payload ->
        if (payload.getClaim(TOKEN_USE).asString() != REFRESH) invalidToken()
        payload.getClaim("user_id").asLong() ?: invalidToken()
    }

    private fun isAccessTokenUse(payload: Payload): Boolean {
        val use = payload.getClaim(TOKEN_USE)
        // GMS access tokens predate the token_use claim.
        return use.asString() == ACCESS || use.isMissing
    }

    private fun sign(login: String, userId: Long, use: String, expireMillis: Long): String =
        JWT.create()
            .withSubject(login)
            .withClaim("user_id", userId)
            .withClaim(TOKEN_USE, use)
            .withExpiresAt(Date(System.currentTimeMillis() + expireMillis))
            .sign(algorithm)

    private fun verified(token: String): Payload = try {
        verifier.verify(token)
    } catch (_: Exception) {
        throw ApiException(HttpStatusCode.Unauthorized, "Invalid or expired token")
    }

    private fun invalidToken(): Nothing =
        throw ApiException(HttpStatusCode.Unauthorized, "Invalid or expired token")

    private companion object {
        const val TOKEN_USE = "token_use"
        const val ACCESS = "access"
        const val REFRESH = "refresh"
    }
}
