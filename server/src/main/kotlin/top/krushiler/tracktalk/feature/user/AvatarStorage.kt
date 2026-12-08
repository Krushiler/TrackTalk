package top.krushiler.tracktalk.feature.user

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal interface AvatarStorage {
    suspend fun upload(data: ByteArray, contentType: String): String
    suspend fun delete(key: String?)
    suspend fun read(key: String): ByteArray?
}

internal const val AVATAR_PATH = "/avatars"
internal const val MAX_AVATAR_BYTES = 5 * 1024 * 1024
private val extensions = mapOf(
    "image/jpeg" to "jpg",
    "image/jpg" to "jpg",
    "image/png" to "png",
    "image/webp" to "webp",
    "image/gif" to "gif",
)
internal val allowedAvatarTypes = extensions.keys
private val avatarKeyPattern = Regex("[0-9a-f]{32}\\.(jpg|png|webp|gif)")

internal fun avatarContentType(key: String): String? =
    avatarKeyPattern.matchEntire(key)?.groupValues?.get(1)?.let { extension ->
        extensions.entries.first { it.value == extension }.key
    }

internal fun avatarUrl(key: String?): String? =
    key?.takeIf { avatarContentType(it) != null }?.let { "/users$AVATAR_PATH/$it" }

internal fun newAvatarKey(contentType: String): String =
    UUID.randomUUID().toString().replace("-", "") + "." + extensions.getValue(contentType)

internal class InMemoryAvatarStorage : AvatarStorage {
    private val objects = ConcurrentHashMap<String, ByteArray>()

    override suspend fun upload(data: ByteArray, contentType: String): String {
        val key = newAvatarKey(contentType)
        objects[key] = data
        return key
    }

    override suspend fun delete(key: String?) {
        if (key != null) objects.remove(key)
    }

    override suspend fun read(key: String): ByteArray? = objects[key]
}
