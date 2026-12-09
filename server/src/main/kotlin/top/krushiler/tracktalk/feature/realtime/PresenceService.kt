package top.krushiler.tracktalk.feature.realtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.krushiler.tracktalk.feature.friendship.FriendshipRepository

internal class PresenceService(
    private val realtime: RealtimeService,
    private val friendships: FriendshipRepository,
) {
    private val mutex = Mutex()
    // Each connected user has one snapshot shared by all of their sockets.
    private val snapshots = mutableMapOf<Long, MutableStateFlow<Map<Long, Boolean>>>()

    suspend fun connect(userId: Long, socket: ClientSocket): StateFlow<Map<Long, Boolean>> = mutex.withLock {
        val existing = snapshots[userId]
        if (existing != null) {
            realtime.connect(userId, socket)
            return@withLock existing.asStateFlow()
        }

        val friendStatuses = friendships.acceptedFriendIds(userId).associateWith(realtime::isOnline)
        val snapshot = MutableStateFlow(friendStatuses)
        snapshots[userId] = snapshot
        realtime.connect(userId, socket)
        friendStatuses.keys.forEach { friendId -> updateFriendStatus(friendId, userId, online = true) }
        snapshot.asStateFlow()
    }

    suspend fun disconnect(userId: Long, socket: ClientSocket) = mutex.withLock {
        realtime.disconnect(userId, socket)
        if (realtime.isOnline(userId)) return@withLock

        val friends = snapshots.remove(userId)?.value.orEmpty().keys
        friends.forEach { friendId -> updateFriendStatus(friendId, userId, online = false) }
    }

    suspend fun friendshipAccepted(userId: Long, friendId: Long) = mutex.withLock {
        updateFriendStatus(userId, friendId, realtime.isOnline(friendId))
        updateFriendStatus(friendId, userId, realtime.isOnline(userId))
    }

    private fun updateFriendStatus(viewerId: Long, friendId: Long, online: Boolean) {
        val snapshot = snapshots[viewerId] ?: return
        snapshot.value = snapshot.value + (friendId to online)
    }
}
