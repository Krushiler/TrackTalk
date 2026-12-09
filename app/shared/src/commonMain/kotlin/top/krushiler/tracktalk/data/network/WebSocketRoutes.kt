package top.krushiler.tracktalk.data.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.parameter
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.encodedPath
import io.ktor.http.isSecure
import io.ktor.http.origin
import io.ktor.http.takeFrom
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import top.krushiler.tracktalk.GmsJson
import top.krushiler.tracktalk.ws.RealtimeEvent

class WebSocketRoutes(
    private val http: HttpClient,
    private val appBuild: Int,
    baseUrl: String,
) {
    private val url = URLBuilder().apply {
        takeFrom(baseUrl.ifBlank { URLBuilder.origin })
        protocol = if (protocol.isSecure()) URLProtocol.WSS else URLProtocol.WS
        encodedPath = "/ws"
    }.buildString()

    fun events(token: String): Flow<RealtimeEvent> = flow {
        http.webSocket(urlString = url, request = {
            parameter("token", token)
            parameter("app_build", appBuild)
            parameter("presence", 1)
        }) {
            for (frame in incoming) {
                if (frame !is Frame.Text) continue
                this@flow.emit(GmsJson.decodeFromString(RealtimeEvent.serializer(), frame.readText()))
            }
            val reason = closeReason.await() ?: return@webSocket
            if (reason.code == CloseReason.Codes.VIOLATED_POLICY.code && reason.message == "Unauthorized") {
                throw ApiException(HttpStatusCode.Unauthorized, reason.message)
            }
        }
    }
}
