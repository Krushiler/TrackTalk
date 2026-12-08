package top.krushiler.tracktalk.feature.user

import io.minio.BucketExistsArgs
import io.minio.GetObjectArgs
import io.minio.MakeBucketArgs
import io.minio.MinioClient
import io.minio.PutObjectArgs
import io.minio.RemoveObjectArgs
import io.minio.errors.ErrorResponseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.krushiler.tracktalk.config.S3AvatarConfig

internal class S3AvatarStorage(config: S3AvatarConfig) : AvatarStorage {
    private val bucket = config.bucket
    private val client = MinioClient.builder()
        .endpoint(config.endpoint.let { if ("://" in it) it else "http://$it" })
        .credentials(config.accessKey, config.secretKey)
        .region(config.region)
        .build()
        .apply { setTimeout(5_000, 15_000, 15_000) }

    override suspend fun upload(data: ByteArray, contentType: String): String = withContext(Dispatchers.IO) {
        val key = newAvatarKey(contentType)
        ensureBucket()
        data.inputStream().use { input ->
            client.putObject(
                PutObjectArgs.builder().bucket(bucket)
                    .`object`(key)
                    .stream(input, data.size.toLong(), -1)
                    .contentType(contentType)
                    .build(),
            )
        }
        key
    }

    override suspend fun read(key: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            client.getObject(GetObjectArgs.builder().bucket(bucket).`object`(key).build()).use { input ->
                val bytes = input.readNBytes(MAX_AVATAR_BYTES + 1)
                check(bytes.size <= MAX_AVATAR_BYTES) { "Stored avatar exceeds the size limit" }
                bytes
            }
        } catch (error: ErrorResponseException) {
            if (error.errorResponse().code() in setOf("NoSuchKey", "NoSuchBucket")) null else throw error
        }
    }

    override suspend fun delete(key: String?) {
        if (key == null || avatarContentType(key) == null) return
        withContext(Dispatchers.IO) {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).`object`(key).build())
        }
    }

    private fun ensureBucket() {
        if (client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) return
        try {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build())
        } catch (error: ErrorResponseException) {
            if (error.errorResponse().code() != "BucketAlreadyOwnedByYou") throw error
        }
    }
}
