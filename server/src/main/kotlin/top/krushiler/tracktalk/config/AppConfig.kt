package top.krushiler.tracktalk.config

import java.io.File

data class AppConfig(
    val host: String = "0.0.0.0",
    val port: Int = 8080,
    val jwtSecret: String,
    val jwtExpireMinutes: Long = 60L * 24L * 7L,
    val jwtRefreshExpireMinutes: Long = 60L * 24L * 30L,
    val minAppBuild: Int = 1,
    val bcryptCost: Int = 12,
    val databaseUrl: String? = null,
    val avatarStorage: S3AvatarConfig? = null,
    val chatStorageBucket: String = "tracktalk-chat",
    val redisUrl: String? = null,
) {
    companion object {
        fun fromEnvironment(): AppConfig {
            val dotenv = loadDotEnv()
            val jwtSecret = env(dotenv, "JWT_SECRET")
                ?: error("JWT_SECRET is missing. Set it in the environment or server/.env (see server/.env.example).")
            val databaseUrl = env(dotenv, "DATABASE_URL")
            return AppConfig(
                host = env(dotenv, "HOST") ?: "0.0.0.0",
                port = env(dotenv, "PORT")?.toIntOrNull() ?: 8080,
                jwtSecret = jwtSecret,
                jwtExpireMinutes = env(dotenv, "JWT_EXPIRE_MINUTES")?.toLongOrNull()
                    ?: (60L * 24L * 7L),
                jwtRefreshExpireMinutes = env(dotenv, "JWT_REFRESH_EXPIRE_MINUTES")?.toLongOrNull()
                    ?: (60L * 24L * 30L),
                minAppBuild = env(dotenv, "MIN_APP_BUILD")?.toIntOrNull() ?: 1,
                bcryptCost = env(dotenv, "BCRYPT_COST")?.toIntOrNull()?.coerceIn(4, 31) ?: 12,
                databaseUrl = databaseUrl,
                avatarStorage = S3AvatarConfig.fromEnvironment(dotenv, required = databaseUrl != null),
                chatStorageBucket = env(dotenv, "S3_CHAT_BUCKET") ?: "tracktalk-chat",
                redisUrl = env(dotenv, "REDIS_URL"),
            )
        }
    }
}

class S3AvatarConfig(
    val endpoint: String,
    val accessKey: String,
    val secretKey: String,
    val bucket: String,
    val region: String,
) {
    companion object {
        internal fun fromEnvironment(dotenv: Map<String, String>, required: Boolean): S3AvatarConfig? {
            val endpoint = env(dotenv, "S3_ENDPOINT_URL")
            val accessKey = env(dotenv, "S3_ACCESS_KEY")
            val secretKey = env(dotenv, "S3_SECRET_KEY")
            if (!required && endpoint == null && accessKey == null && secretKey == null) return null
            return S3AvatarConfig(
                endpoint = requireNotNull(endpoint) { "S3_ENDPOINT_URL is missing" },
                accessKey = requireNotNull(accessKey) { "S3_ACCESS_KEY is missing" },
                secretKey = requireNotNull(secretKey) { "S3_SECRET_KEY is missing" },
                bucket = env(dotenv, "S3_BUCKET") ?: "gms-images",
                region = env(dotenv, "S3_REGION") ?: "us-east-1",
            )
        }
    }
}

internal fun loadDotEnv(): Map<String, String> {
    val file = sequenceOf(File(".env"), File("server/.env")).firstOrNull { it.isFile } ?: return emptyMap()
    return parseDotEnv(file.readText())
}

internal fun parseDotEnv(text: String): Map<String, String> {
    val values = linkedMapOf<String, String>()
    text.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val body = line.removePrefix("export ").trim()
        val separator = body.indexOf('=')
        if (separator <= 0) return@forEach
        val key = body.substring(0, separator).trim()
        var value = body.substring(separator + 1).trim()
        if (value.length >= 2 &&
            ((value.startsWith("\"") && value.endsWith("\"")) || (value.startsWith("'") && value.endsWith("'")))
        ) {
            value = value.substring(1, value.length - 1)
        }
        values[key] = value
    }
    return values
}

private fun env(dotenv: Map<String, String>, name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: dotenv[name]?.takeIf { it.isNotBlank() }
