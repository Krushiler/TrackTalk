package top.krushiler.tracktalk

import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import top.krushiler.tracktalk.config.AppConfig
import top.krushiler.tracktalk.dto.LoginResponse
import top.krushiler.tracktalk.dto.RefreshResponse
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.User
import top.krushiler.tracktalk.http.ErrorResponse
import top.krushiler.tracktalk.http.UpdateRequiredResponse
import top.krushiler.tracktalk.ws.RealtimeEvent

class ApplicationTest {
    @Test
    fun profileAvatarCanBeFetchedReplacedAndRemoved() = testApplication {
        application { module(testConfig) }
        val login = client.login("ada", "secret")
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNwaPgPAALDAcBv0mA2AAAAAElFTkSuQmCC",
        )

        suspend fun upload(): String {
            val response = client.put("/users/me/avatar") {
                header("X-App-Build", "1")
                header(HttpHeaders.Authorization, "Bearer ${login.accessToken}")
                setBody(MultiPartFormDataContent(formData {
                    append("file", png, Headers.build {
                        append(HttpHeaders.ContentType, "image/png")
                        append(HttpHeaders.ContentDisposition, "filename=\"avatar.png\"")
                    })
                }))
            }
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
            return assertNotNull(GmsJson.decodeFromString<User>(response.bodyAsText()).avatarUrl)
        }

        val oldUrl = upload()
        val me = client.get("/users/me") { gms(login.accessToken) }
        assertEquals(oldUrl, GmsJson.decodeFromString<User>(me.bodyAsText()).avatarUrl)
        val image = client.get(oldUrl) { gms(login.accessToken) }
        assertEquals(HttpStatusCode.OK, image.status)
        assertEquals("image/png", image.headers[HttpHeaders.ContentType])
        assertContentEquals(png, image.bodyAsBytes())
        assertEquals(HttpStatusCode.Unauthorized, client.get(oldUrl) { gms() }.status)

        val newUrl = upload()
        assertNotEquals(oldUrl, newUrl)
        assertEquals(HttpStatusCode.NotFound, client.get(oldUrl) { gms(login.accessToken) }.status)
        assertContentEquals(png, client.get(newUrl) { gms(login.accessToken) }.bodyAsBytes())

        val removed = client.delete("/users/me/avatar") { gms(login.accessToken) }
        assertEquals(HttpStatusCode.OK, removed.status)
        assertNull(GmsJson.decodeFromString<User>(removed.bodyAsText()).avatarUrl)
        assertEquals(HttpStatusCode.NotFound, client.get(newUrl) { gms(login.accessToken) }.status)
    }

    @Test
    fun rootAndHealthDoNotRequireAppBuild() = testApplication {
        application { module(testConfig) }

        val root = client.get("/")
        assertEquals(HttpStatusCode.OK, root.status)
        assertEquals("""{"message":"GMS Server"}""", root.bodyAsText())

        val health = client.get("/health")
        assertEquals(HttpStatusCode.OK, health.status)
        assertEquals("""{"status":"ok"}""", health.bodyAsText())
    }

    @Test
    fun loginRegistersThenRejectsAWrongPassword() = testApplication {
        application { module(testConfig) }

        val missingHeader = client.post("/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"login":"ada","password":"secret"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, missingHeader.status)
        assertEquals(
            "Missing X-App-Build header",
            GmsJson.decodeFromString<ErrorResponse>(missingHeader.bodyAsText()).detail,
        )

        val outdated = client.post("/login") {
            header("X-App-Build", "0")
            contentType(ContentType.Application.Json)
            setBody("""{"login":"ada","password":"secret"}""")
        }
        assertEquals(HttpStatusCode.UpgradeRequired, outdated.status)
        assertEquals(1, GmsJson.decodeFromString<UpdateRequiredResponse>(outdated.bodyAsText()).minBuild)

        val created = client.login("ada", "secret")
        assertTrue(created.isNewUser)
        assertEquals("ada", created.username)
        assertEquals("bearer", created.tokenType)
        assertTrue(created.refreshToken.isNotBlank())

        val again = client.login("ada", "secret")
        assertFalse(again.isNewUser)
        assertEquals(created.userId, again.userId)

        val rejected = client.post("/login") {
            gms()
            setBody("""{"login":"ada","password":"wrong"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, rejected.status)

        val me = client.get("/users/me") {
            gms(created.accessToken)
        }
        assertEquals(HttpStatusCode.OK, me.status)
        assertTrue(me.bodyAsText().contains("\"login\":\"ada\""))
    }

    @Test
    fun refreshTokenIssuesANewAccessTokenAndCannotAuthorizeRequests() = testApplication {
        application { module(testConfig) }
        val created = client.login("ada", "secret")

        val refreshed = client.post("/refresh") {
            gms()
            setBody("""{"refresh_token":"${created.refreshToken}"}""")
        }
        assertEquals(HttpStatusCode.OK, refreshed.status, refreshed.bodyAsText())
        val tokens = GmsJson.decodeFromString<RefreshResponse>(refreshed.bodyAsText())
        assertEquals("bearer", tokens.tokenType)
        assertTrue(tokens.accessToken.isNotBlank())
        assertTrue(tokens.refreshToken.isNotBlank())

        val me = client.get("/users/me") { gms(tokens.accessToken) }
        assertEquals(HttpStatusCode.OK, me.status)

        val refreshAsAccess = client.get("/users/me") { gms(created.refreshToken) }
        assertEquals(HttpStatusCode.Unauthorized, refreshAsAccess.status)

        val accessAsRefresh = client.post("/refresh") {
            gms()
            setBody("""{"refresh_token":"${created.accessToken}"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, accessAsRefresh.status)

        val rejected = client.post("/refresh") {
            gms()
            setBody("""{"refresh_token":"not-a-token"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, rejected.status)
    }

    @Test
    fun chatMessageIsDeliveredOnTheGmsWebSocket() = testApplication {
        application { module(testConfig) }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")

        val requested = client.post("/users/friend-request") {
            gms(ada.accessToken)
            setBody("""{"friend_login":"grace"}""")
        }
        assertEquals(HttpStatusCode.Created, requested.status)

        val accepted = client.post("/users/${ada.userId}/accept-friend") {
            gms(grace.accessToken)
        }
        assertEquals(HttpStatusCode.OK, accepted.status)

        val sockets = createClient {
            install(WebSockets)
        }
        sockets.webSocket(
            urlString = "/ws?token=${grace.accessToken}",
            request = { header("X-App-Build", "1") },
        ) {
            val sent = client.post("/users/${grace.userId}/messages") {
                gms(ada.accessToken)
                setBody("""{"body":"hello"}""")
            }
            assertEquals(HttpStatusCode.Created, sent.status)
            val message = GmsJson.decodeFromString<ChatMessage>(sent.bodyAsText())

            val frame = withTimeout(5_000) { incoming.receive() as Frame.Text }
            val event = GmsJson.decodeFromString(RealtimeEvent.serializer(), frame.readText())
            val chat = assertIs<RealtimeEvent.ChatMessage>(event)
            assertEquals(message.id, chat.data.messageId)
            assertEquals(ada.userId, chat.data.userId)
        }
    }

    @Test
    fun friendPresenceCountsEverySocketAndRefreshesAfterDisconnect() = testApplication {
        application { module(testConfig) }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")
        client.befriend(ada, grace)

        val sockets = createClient { install(WebSockets) }
        val adaUrl = "/ws?token=${ada.accessToken}&app_build=1&presence=1"
        val graceUrl = "/ws?token=${grace.accessToken}&app_build=1&presence=1"
        sockets.webSocket(adaUrl) adaSocket@{
            assertEquals(mapOf(grace.userId to false), receivePresence())

            val first = sockets.webSocketSession(graceUrl)
            assertEquals(mapOf(ada.userId to true), first.receivePresence())
            assertEquals(mapOf(grace.userId to true), receivePresence())

            val second = sockets.webSocketSession(graceUrl)
            assertEquals(mapOf(ada.userId to true), second.receivePresence())
            first.close()
            try {
                assertNull(withTimeoutOrNull(250) { incoming.receive() })
                val sent = client.post("/users/${ada.userId}/messages") {
                    gms(grace.accessToken)
                    setBody("""{"body":"hello from the second connection"}""")
                }
                assertEquals(HttpStatusCode.Created, sent.status, sent.bodyAsText())
                val message = GmsJson.decodeFromString<ChatMessage>(sent.bodyAsText())
                assertEquals(message.id, assertIs<RealtimeEvent.ChatMessage>(receiveRealtime()).data.messageId)

                val sharing = client.post("/users/${ada.userId}/share-location") { gms(grace.accessToken) }
                assertEquals(HttpStatusCode.OK, sharing.status)
                val location = client.post("/users/location") {
                    gms(grace.accessToken)
                    setBody("""{"latitude":1.5,"longitude":2.5}""")
                }
                assertEquals(HttpStatusCode.NoContent, location.status)
                val update = assertIs<RealtimeEvent.FriendLocationUpdate>(receiveRealtime()).data
                assertEquals(grace.userId, update.userId)
                assertEquals(1.5, update.latitude)
            } finally {
                second.cancel()
            }
            assertEquals(mapOf(grace.userId to false), receivePresence())

            sockets.webSocket(graceUrl) {
                assertEquals(mapOf(ada.userId to true), receivePresence())
                assertEquals(mapOf(grace.userId to true), this@adaSocket.receivePresence())
            }
        }
        sockets.webSocket(adaUrl) {
            assertEquals(mapOf(grace.userId to false), receivePresence())
        }
    }

    @Test
    fun friendPresenceIsPrivateUntilAcceptanceAndUpdatesBothConnectedFriends() = testApplication {
        application { module(testConfig) }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")
        val outsider = client.login("outsider", "secret")
        val request = client.post("/users/friend-request") {
            gms(ada.accessToken)
            setBody("""{"friend_login":"${grace.login}"}""")
        }
        assertEquals(HttpStatusCode.Created, request.status)

        val sockets = createClient { install(WebSockets) }
        sockets.webSocket("/ws?token=${outsider.accessToken}&app_build=1&presence=1") outsiderSocket@{
            assertEquals(emptyMap(), receivePresence())
            sockets.webSocket("/ws?token=${ada.accessToken}&app_build=1&presence=1") adaSocket@{
                assertEquals(emptyMap(), receivePresence())
                sockets.webSocket("/ws?token=${grace.accessToken}&app_build=1&presence=1") {
                    assertEquals(emptyMap(), receivePresence())
                    val accepted = client.post("/users/${ada.userId}/accept-friend") { gms(grace.accessToken) }
                    assertEquals(HttpStatusCode.OK, accepted.status)
                    assertEquals(mapOf(ada.userId to true), receivePresence())
                    assertEquals(mapOf(grace.userId to true), this@adaSocket.receivePresence())
                    assertNull(withTimeoutOrNull(250) { this@outsiderSocket.incoming.receive() })
                }
            }
        }
    }

    @Test
    fun appBuildQueryFallbackIsLimitedToWebSocketRoute() = testApplication {
        application { module(testConfig) }
        assertEquals(HttpStatusCode.UpgradeRequired, client.get("/ws?app_build=0").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/ws?app_build=bad").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/users/me?app_build=1").status)
        val headerTakesPrecedence = client.get("/ws?app_build=1") { header("X-App-Build", "0") }
        assertEquals(HttpStatusCode.UpgradeRequired, headerTakesPrecedence.status)
    }

}

private val testConfig = AppConfig(jwtSecret = "test-secret", bcryptCost = 4)

private suspend fun WebSocketSession.receiveRealtime(): RealtimeEvent = withTimeout(5_000) {
    val frame = assertIs<Frame.Text>(incoming.receive())
    GmsJson.decodeFromString<RealtimeEvent>(frame.readText())
}

private suspend fun WebSocketSession.receivePresence(): Map<Long, Boolean> =
    assertIs<RealtimeEvent.FriendPresence>(receiveRealtime()).data.friends.associate { it.userId to it.online }

private fun io.ktor.client.request.HttpRequestBuilder.gms(token: String? = null) {
    header("X-App-Build", "1")
    contentType(ContentType.Application.Json)
    if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
}

private suspend fun io.ktor.client.HttpClient.login(login: String, password: String): LoginResponse {
    val response = post("/login") {
        gms()
        setBody("""{"login":"$login","password":"$password"}""")
    }
    assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    return GmsJson.decodeFromString(response.bodyAsText())
}

private suspend fun io.ktor.client.HttpClient.befriend(first: LoginResponse, second: LoginResponse) {
    val request = post("/users/friend-request") {
        gms(first.accessToken)
        setBody("""{"friend_login":"${second.login}"}""")
    }
    assertEquals(HttpStatusCode.Created, request.status, request.bodyAsText())
    val response = post("/users/${first.userId}/accept-friend") { gms(second.accessToken) }
    assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
}
