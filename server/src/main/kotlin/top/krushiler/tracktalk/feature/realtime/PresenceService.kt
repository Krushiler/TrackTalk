package top.krushiler.tracktalk.feature.realtime

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.krushiler.tracktalk.feature.friendship.FriendshipRepository
import kotlin.time.Duration.Companion.milliseconds

internal class PresenceService(
    private val realtime: RealtimeService,
    private val friendships: FriendshipRepository,
    private val cache: RedisPresenceCache?,
) : AutoCloseable {
    private val mutex = Mutex()
    // Each connected user has one snapshot shared by all of their sockets.
    private val snapshots = mutableMapOf<Long, MutableStateFlow<Map<Long, Boolean>>>()

    suspend fun connect(userId: Long, socket: ClientSocket): StateFlow<Map<Long, Boolean>> = mutex.withLock {
        val existing = snapshots[userId]
        if (existing != null) {
            realtime.connect(userId, socket)
            return@withLock existing.asStateFlow()
        }

        val friendStatuses = loadFriendStatuses(friendships.acceptedFriendIds(userId))
        val snapshot = MutableStateFlow(friendStatuses)
        snapshots[userId] = snapshot
        realtime.connect(userId, socket)
        cache?.renew(listOf(userId))
        friendStatuses.keys.forEach { friendId -> updateFriendStatus(friendId, userId, online = true) }
        snapshot.asStateFlow()
    }

    suspend fun disconnect(userId: Long, socket: ClientSocket) = mutex.withLock {
        realtime.disconnect(userId, socket)
        if (realtime.hasLocalConnection(userId)) return@withLock

        val friends = snapshots.remove(userId)?.value?.keys ?: return@withLock
        cache?.remove(userId)
        val viewers = friends.filter(snapshots::containsKey)
        if (viewers.isEmpty()) return@withLock
        val online = cache?.onlineElsewhere(listOf(userId))?.contains(userId) == true
        viewers.forEach { friendId -> updateFriendStatus(friendId, userId, online) }
    }

    suspend fun friendshipAccepted(userId: Long, friendId: Long) = mutex.withLock {
        if (userId !in snapshots && friendId !in snapshots) return@withLock
        val statuses = loadFriendStatuses(listOf(userId, friendId))
        updateFriendStatus(userId, friendId, statuses.getValue(friendId))
        updateFriendStatus(friendId, userId, statuses.getValue(userId))
    }

    suspend fun refreshFromRedis() {
        val cache = cache ?: return
        while (true) {
            delay(5_000.milliseconds)
            mutex.withLock {
                cache.renew(snapshots.keys)
                val friendIds = snapshots.values.flatMapTo(mutableSetOf()) { it.value.keys }
                val statuses = loadFriendStatuses(friendIds)
                for (snapshot in snapshots.values) {
                    snapshot.value = snapshot.value.keys.associateWith(statuses::getValue)
                }
            }
        }
    }

    override fun close() {
        cache?.close()
    }

    private suspend fun loadFriendStatuses(friendIds: Collection<Long>): Map<Long, Boolean> {
        val statuses = friendIds.associateWithTo(mutableMapOf(), realtime::hasLocalConnection)
        val remote = cache?.onlineElsewhere(statuses.filterValues { !it }.keys).orEmpty()
        remote.forEach { statuses[it] = true }
        return statuses
    }

    private fun updateFriendStatus(viewerId: Long, friendId: Long, online: Boolean) {
        val snapshot = snapshots[viewerId] ?: return
        snapshot.value += (friendId to online)
    }
}
