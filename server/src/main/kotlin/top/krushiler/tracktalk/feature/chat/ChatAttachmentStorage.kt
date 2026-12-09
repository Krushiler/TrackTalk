package top.krushiler.tracktalk.feature.chat

import io.minio.BucketExistsArgs
import io.minio.GetObjectArgs
import io.minio.MakeBucketArgs
import io.minio.MinioClient
import io.minio.PutObjectArgs
import io.minio.RemoveObjectArgs
import io.minio.errors.ErrorResponseException
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.krushiler.tracktalk.config.S3AvatarConfig

/** Methods use blocking I/O and are called on the I/O dispatcher. */
internal interface ChatAttachmentStorage {
    suspend fun put(key: String, file: Path, size: Long, contentType: String)
    fun open(key: String, range: LongRange?): InputStream?
    fun delete(key: String)
}

internal class InMemoryChatAttachmentStorage : ChatAttachmentStorage {
    private val objects = ConcurrentHashMap<String, ByteArray>()

    override suspend fun put(key: String, file: Path, size: Long, contentType: String) {
        objects[key] = Files.readAllBytes(file)
    }

    override fun open(key: String, range: LongRange?): InputStream? = objects[key]?.let { bytes ->
        if (range == null) bytes.inputStream() else {
            ByteArrayInputStream(bytes, range.first.toInt(), (range.last - range.first + 1).toInt())
        }
    }

    override fun delete(key: String) {
        objects.remove(key)
    }
}

internal class S3ChatAttachmentStorage(config: S3AvatarConfig, private val bucket: String) : ChatAttachmentStorage {
    private val client = MinioClient.builder()
        .endpoint(config.endpoint.let { if ("://" in it) it else "http://$it" })
        .credentials(config.accessKey, config.secretKey)
        .region(config.region)
        .build()
        .apply { setTimeout(5_000, 30_000, 30_000) }
    private val bucketMutex = Mutex()
    private var bucketReady = false

    override suspend fun put(key: String, file: Path, size: Long, contentType: String) {
        ensureBucket()
        Files.newInputStream(file).use { input ->
            client.putObject(
                PutObjectArgs.builder().bucket(bucket)
                    .`object`(key)
                    .stream(input, size, -1)
                    .contentType(contentType)
                    .build(),
            )
        }
    }

    override fun open(key: String, range: LongRange?): InputStream? = try {
        val request = GetObjectArgs.builder().bucket(bucket).`object`(key)
        if (range != null) request.offset(range.first).length(range.last - range.first + 1)
        client.getObject(request.build())
    } catch (error: ErrorResponseException) {
        if (error.errorResponse().code() in setOf("NoSuchKey", "NoSuchBucket")) null else throw error
    }

    override fun delete(key: String) {
        client.removeObject(RemoveObjectArgs.builder().bucket(bucket).`object`(key).build())
    }

    private suspend fun ensureBucket() = bucketMutex.withLock {
        if (bucketReady) return@withLock
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
            try {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build())
            } catch (error: ErrorResponseException) {
                if (error.errorResponse().code() != "BucketAlreadyOwnedByYou") throw error
            }
        }
        bucketReady = true
    }
}
