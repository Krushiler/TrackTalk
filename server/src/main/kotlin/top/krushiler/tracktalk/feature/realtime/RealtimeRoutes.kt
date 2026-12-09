package top.krushiler.tracktalk.feature.realtime

import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.Route
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.krushiler.tracktalk.GmsJson
import top.krushiler.tracktalk.feature.auth.TokenService
import top.krushiler.tracktalk.feature.user.UserService
import top.krushiler.tracktalk.http.ApiException
import top.krushiler.tracktalk.ws.FriendPresenceData
import top.krushiler.tracktalk.ws.FriendPresenceEntry
import top.krushiler.tracktalk.ws.RealtimeEvent

internal fun Route.realtimeRoutes(
    presence: PresenceService,
    tokens: TokenService,
    users: UserService,
) {
    webSocket("/ws") {
        val userId = try {
            val token = call.request.queryParameters["token"]
            if (token.isNullOrBlank()) {
                throw ApiException(HttpStatusCode.Unauthorized, "Missing token")
            }
            val id = tokens.userId(token)
            users.require(id)
            id
        } catch (_: ApiException) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
            return@webSocket
        }
        val socket = ClientSocket { text -> send(Frame.Text(text)) }
        try {
            val snapshot = presence.connect(userId, socket)
            coroutineScope {
                val sender = if (call.request.queryParameters["presence"] == "1") {
                    launch {
                        snapshot.collect { friends ->
                            val entries = friends.map { (id, online) -> FriendPresenceEntry(id, online) }
                            val event = RealtimeEvent.FriendPresence(FriendPresenceData(entries))
                            socket.send(GmsJson.encodeToString(RealtimeEvent.serializer(), event))
                        }
                    }
                } else {
                    null
                }
                try {
                    for (frame in incoming) {
                        frame.readBytes()
                    }
                } finally {
                    sender?.cancel()
                }
            }
        } finally {
            withContext(NonCancellable) { presence.disconnect(userId, socket) }
        }
    }
}
