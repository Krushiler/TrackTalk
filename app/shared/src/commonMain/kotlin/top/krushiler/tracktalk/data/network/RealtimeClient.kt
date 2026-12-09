package top.krushiler.tracktalk.data.network

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.krushiler.tracktalk.ws.RealtimeEvent
import kotlin.time.Duration.Companion.seconds

class RealtimeClient(
    private val sockets: WebSocketRoutes,
    private val accessToken: AccessTokenStore,
    private val http: HttpRoutes,
) {
    private val sessionMutex = Mutex()
    private val eventsFlow = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<RealtimeEvent> = eventsFlow.asSharedFlow()
    private val presenceFlow = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    val presence: StateFlow<Map<Long, Boolean>> = presenceFlow.asStateFlow()

    suspend fun runSession() = withContext(Dispatchers.Default) {
        sessionMutex.withLock {
            accessToken.hasAccessToken.collectLatest { signedIn ->
                if (signedIn) reconnect()
            }
        }
    }

    private suspend fun reconnect() {
        while (true) {
            val token = accessToken.token ?: return
            try {
                collectEvents(token)
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                if (error is ApiException && error.status == HttpStatusCode.Unauthorized &&
                    token == accessToken.token && accessToken.refreshToken != null
                ) {
                    // This authenticated request uses the HTTP client's shared refresh flow.
                    try {
                        http.me()
                    } catch (_: Throwable) {
                        currentCoroutineContext().ensureActive()
                    }
                }
            }
            delay(1.seconds)
        }
    }

    private suspend fun collectEvents(token: String) {
        try {
            sockets.events(token).collect { event ->
                when (event) {
                    is RealtimeEvent.FriendPresence -> {
                        presenceFlow.value = event.data.friends.associate { it.userId to it.online }
                    }
                    else -> eventsFlow.emit(event)
                }
            }
        } finally {
            presenceFlow.value = emptyMap()
        }
    }
}
