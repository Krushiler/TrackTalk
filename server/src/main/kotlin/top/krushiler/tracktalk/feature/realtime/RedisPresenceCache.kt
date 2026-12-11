package top.krushiler.tracktalk.feature.realtime

import java.net.URI
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import redis.clients.jedis.DefaultJedisClientConfig
import redis.clients.jedis.RedisClient
import redis.clients.jedis.exceptions.JedisException
import redis.clients.jedis.util.JedisURIHelper

internal class RedisPresenceCache(url: String) : AutoCloseable {
    private val client = URI.create(url).let { uri ->
        RedisClient.builder()
            .hostAndPort(JedisURIHelper.getHostAndPort(uri))
            .clientConfig(
                DefaultJedisClientConfig.builder(uri)
                    .connectionTimeoutMillis(500)
                    .socketTimeoutMillis(500)
                    .build(),
            )
            .build()
    }
    private val instanceId = UUID.randomUUID().toString()
    private val logger = LoggerFactory.getLogger(RedisPresenceCache::class.java)
    private var retryAt: TimeMark? = null

    suspend fun renew(userIds: Collection<Long>) {
        if (userIds.isEmpty()) return
        execute {
            for (batch in userIds.chunked(BATCH_SIZE)) {
                eval(RENEW, batch.map(::key), listOf(instanceId, LEASE_MILLIS.toString()))
            }
        }
    }

    suspend fun remove(userId: Long) {
        execute { zrem(key(userId), instanceId) }
    }

    suspend fun onlineElsewhere(userIds: Collection<Long>): Set<Long> {
        if (userIds.isEmpty()) return emptySet()
        return execute {
            buildSet {
                for (batch in userIds.chunked(BATCH_SIZE)) {
                    val counts = eval(READ, batch.map(::key), listOf(instanceId)) as List<*>
                    counts.forEachIndexed { index, count ->
                        if (count == 1L) add(batch[index])
                    }
                }
            }
        }.orEmpty()
    }

    private suspend fun <T> execute(command: RedisClient.() -> T): T? {
        if (retryAt?.hasNotPassedNow() == true) return null
        return try {
            withContext(Dispatchers.IO) { client.command() }.also { retryAt = null }
        } catch (error: JedisException) {
            if (retryAt == null) {
                logger.warn("Redis presence cache unavailable ({})", error.javaClass.simpleName)
            }
            retryAt = TimeSource.Monotonic.markNow() + 5.seconds
            null
        }
    }

    override fun close() = client.close()

    private fun key(userId: Long) = "tracktalk:presence:v1:$userId"

    private companion object {
        const val LEASE_MILLIS = 30_000L
        const val BATCH_SIZE = 500
        const val REDIS_TIME = """
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
        """
        const val RENEW = REDIS_TIME + """
            for _, key in ipairs(KEYS) do
                redis.call('ZREMRANGEBYSCORE', key, '-inf', now)
                redis.call('ZADD', key, now + ARGV[2], ARGV[1])
                redis.call('PEXPIRE', key, ARGV[2])
            end
        """
        const val READ = REDIS_TIME + """
            local result = {}
            for i, key in ipairs(KEYS) do
                local active = redis.call('ZCOUNT', key, '(' .. now, '+inf')
                local own = redis.call('ZSCORE', key, ARGV[1])
                if own and tonumber(own) > now then active = active - 1 end
                result[i] = active > 0 and 1 or 0
            end
            return result
        """
    }
}
