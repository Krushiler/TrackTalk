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
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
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
import org.junit.Assume.assumeTrue
import top.krushiler.tracktalk.config.AppConfig
import top.krushiler.tracktalk.dto.LoginResponse
import top.krushiler.tracktalk.dto.RefreshResponse
import top.krushiler.tracktalk.feature.chat.VoiceAudioProcessor
import top.krushiler.tracktalk.feature.realtime.RedisPresenceCache
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.ChatMessageType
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
    fun friendPresenceReadsAndRefreshesRemoteConnectionsFromRedis() = testApplication {
        val redisUrl = System.getenv("TRACKTALK_TEST_REDIS_URL")
        assumeTrue("Set TRACKTALK_TEST_REDIS_URL to a dedicated test Redis database", redisUrl != null)
        application { module(testConfig.copy(redisUrl = redisUrl)) }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")
        client.befriend(ada, grace)

        RedisPresenceCache(checkNotNull(redisUrl)).use { first ->
            RedisPresenceCache(redisUrl).use { second ->
                val users = listOf(grace.userId)
                try {
                    first.renew(users)
                    second.renew(users)
                    first.remove(grace.userId)

                    val sockets = createClient { install(WebSockets) }
                    sockets.webSocket("/ws?token=${ada.accessToken}&app_build=1&presence=1") {
                        assertEquals(mapOf(grace.userId to true), receivePresence())
                        second.remove(grace.userId)
                        assertEquals(mapOf(grace.userId to false), receivePresence(timeoutMillis = 10_000))
                    }
                } finally {
                    first.remove(grace.userId)
                    second.remove(grace.userId)
                }
            }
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

    @Test
    fun chatVideoAttachmentsAreOrderedPrivateAndAvailableThroughRealtimeAndHistory() = testApplication {
        application { module(testConfig) }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")
        val outsider = client.login("outsider", "secret")
        client.befriend(ada, grace)
        val clips = listOf(
            ChatTestFile("first.mp4", "video/mp4", byteArrayOf(1, 2, 3, 4)),
            ChatTestFile("second.webm", "video/webm", byteArrayOf(5, 6, 7)),
        )
        val clientMessageId = UUID.randomUUID().toString()
        val sockets = createClient { install(WebSockets) }
        sockets.webSocket(
            urlString = "/ws?token=${grace.accessToken}",
            request = { header("X-App-Build", "1") },
        ) {
            val sent = client.sendChatUpload(ada, grace, "video", clips, "Trip clips", clientMessageId)
            assertEquals(HttpStatusCode.Created, sent.status, sent.bodyAsText())
            val message = GmsJson.decodeFromString<ChatMessage>(sent.bodyAsText())
            assertEquals(ChatMessageType.Video, message.type)
            assertEquals("Trip clips", message.body)
            assertEquals(listOf(0, 1), message.attachments.map { it.position })
            assertEquals(clips.map { it.filename }, message.attachments.map { it.filename })
            assertEquals(clips.map { it.bytes.size.toLong() }, message.attachments.map { it.size })

            val frame = withTimeout(5_000) { incoming.receive() as Frame.Text }
            val event = assertIs<RealtimeEvent.ChatMessage>(GmsJson.decodeFromString<RealtimeEvent>(frame.readText()))
            assertEquals(message.id, event.data.messageId)
            val fetched = client.get("/users/messages/${event.data.messageId}") { gms(grace.accessToken) }
            assertEquals(message.attachments, GmsJson.decodeFromString<ChatMessage>(fetched.bodyAsText()).attachments)

            val retry = client.sendChatUpload(ada, grace, "video", clips, "Trip clips", clientMessageId)
            assertEquals(HttpStatusCode.Created, retry.status, retry.bodyAsText())
            assertEquals(message.id, GmsJson.decodeFromString<ChatMessage>(retry.bodyAsText()).id)
            val conflict = client.sendChatUpload(ada, grace, "video", clips, "A different caption", clientMessageId)
            assertEquals(HttpStatusCode.Conflict, conflict.status)

            val page = client.get("/users/${ada.userId}/messages") { gms(grace.accessToken) }
            assertEquals(HttpStatusCode.OK, page.status)
            val historyMessage = GmsJson.decodeFromString<List<ChatMessage>>(page.bodyAsText()).single()
            assertEquals(message.id, historyMessage.id)
            assertEquals(message.attachments, historyMessage.attachments)

            val path = "/users/messages/${message.id}/attachments/0"
            val full = client.get(path) { gms(ada.accessToken) }
            assertEquals(HttpStatusCode.OK, full.status)
            assertEquals("video/mp4", full.headers[HttpHeaders.ContentType])
            assertContentEquals(clips.first().bytes, full.bodyAsBytes())

            val partial = client.get(path) {
                gms(grace.accessToken)
                header(HttpHeaders.Range, "bytes=1-2")
            }
            assertEquals(HttpStatusCode.PartialContent, partial.status)
            assertEquals("bytes 1-2/4", partial.headers[HttpHeaders.ContentRange])
            assertContentEquals(byteArrayOf(2, 3), partial.bodyAsBytes())
            val missingRange = client.get(path) {
                gms(grace.accessToken)
                header(HttpHeaders.Range, "bytes=10-")
            }
            assertEquals(HttpStatusCode.RequestedRangeNotSatisfiable, missingRange.status)
            assertEquals("bytes */4", missingRange.headers[HttpHeaders.ContentRange])
            assertEquals(HttpStatusCode.NotFound, client.get(path) { gms(outsider.accessToken) }.status)
            assertEquals(HttpStatusCode.Unauthorized, client.get(path) { gms() }.status)
        }
    }

    @Test
    fun chatUploadsRejectInvalidVoiceAndServeGenericFilesAsDownloads() = testApplication {
        val shortAudio = mp4AudioFixture(marker = 1)
        val longAudio = mp4AudioFixture(marker = 2)
        val fragmentedAudio = shortAudio + ByteBuffer.allocate(8).putInt(8).put("moof".encodeToByteArray()).array()
        val opusBytes = byteArrayOf(9, 8, 7)
        val conversions = mutableListOf<String>()
        application {
            module(testConfig, listOf(org.koin.dsl.module {
                single {
                    VoiceAudioProcessor { command, output ->
                        if (command.first() == "ffmpeg") {
                            conversions += command[command.indexOf("-c:a") + 1]
                            Files.write(Path.of(command.last()), shortAudio)
                            true
                        } else {
                            val bytes = Files.readAllBytes(Path.of(command.last()))
                            val details = when {
                                bytes.contentEquals(shortAudio) -> "\"codec_name\":\"aac\",\"duration\":\"0.20\""
                                bytes.contentEquals(fragmentedAudio) -> "\"codec_name\":\"aac\",\"duration\":\"0.20\""
                                bytes.contentEquals(longAudio) -> "\"codec_name\":\"aac\",\"duration\":\"301\""
                                bytes.contentEquals(opusBytes) -> "\"codec_name\":\"opus\""
                                else -> null
                            }
                            if (details != null) {
                                Files.writeString(checkNotNull(output), """{"streams":[{"codec_type":"audio",$details}]}""")
                            }
                            details != null
                        }
                    }
                }
            }))
        }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")
        val voice = ChatTestFile("recording.mp4", "audio/mp4", shortAudio)
        assertEquals(HttpStatusCode.NotFound, client.sendChatUpload(ada, grace, "audio", listOf(voice)).status)
        client.befriend(ada, grace)
        assertEquals(HttpStatusCode.BadRequest, client.sendChatUpload(ada, grace, "audio", listOf(voice), "Caption").status)
        assertEquals(HttpStatusCode.BadRequest, client.sendChatUpload(ada, grace, "audio", listOf(voice, voice)).status)
        assertEquals(HttpStatusCode.UnsupportedMediaType, client.sendChatUpload(ada, grace, "image", listOf(voice)).status)
        val retiredWav = voice.copy(filename = "voice.wav", contentType = "audio/wav")
        assertEquals(HttpStatusCode.UnsupportedMediaType, client.sendChatUpload(ada, grace, "audio", listOf(retiredWav)).status)
        val malformedVoice = voice.copy(bytes = byteArrayOf(1, 2, 3))
        assertEquals(HttpStatusCode.BadRequest, client.sendChatUpload(ada, grace, "audio", listOf(malformedVoice)).status)
        val longVoice = voice.copy(bytes = longAudio)
        assertEquals(HttpStatusCode.PayloadTooLarge, client.sendChatUpload(ada, grace, "audio", listOf(longVoice)).status)
        val emptyPage = client.get("/users/${ada.userId}/messages") { gms(grace.accessToken) }
        assertTrue(GmsJson.decodeFromString<List<ChatMessage>>(emptyPage.bodyAsText()).isEmpty())

        val voiceResponse = client.sendChatUpload(ada, grace, "audio", listOf(voice))
        assertEquals(HttpStatusCode.Created, voiceResponse.status, voiceResponse.bodyAsText())
        val recorded = GmsJson.decodeFromString<ChatMessage>(voiceResponse.bodyAsText())
        assertEquals(ChatMessageType.Audio, recorded.type)
        assertEquals("", recorded.body)
        assertEquals("voice.m4a", recorded.attachments.single().filename)
        assertEquals("audio/mp4", recorded.attachments.single().contentType)
        assertTrue(conversions.isEmpty())

        val fallback = ChatTestFile("recording.webm", "audio/webm", opusBytes)
        val fallbackId = UUID.randomUUID().toString()
        val fallbackResponse = client.sendChatUpload(ada, grace, "audio", listOf(fallback), clientMessageId = fallbackId)
        assertEquals(HttpStatusCode.Created, fallbackResponse.status, fallbackResponse.bodyAsText())
        val normalized = GmsJson.decodeFromString<ChatMessage>(fallbackResponse.bodyAsText())
        assertEquals(recorded.attachments, normalized.attachments)
        val normalizedDownload = client.get("/users/messages/${normalized.id}/attachments/0") { gms(grace.accessToken) }
        assertEquals("audio/mp4", normalizedDownload.headers[HttpHeaders.ContentType])
        assertContentEquals(shortAudio, normalizedDownload.bodyAsBytes())
        val retry = client.sendChatUpload(ada, grace, "audio", listOf(fallback), clientMessageId = fallbackId)
        assertEquals(normalized.id, GmsJson.decodeFromString<ChatMessage>(retry.bodyAsText()).id)
        assertEquals(listOf("aac"), conversions)

        val fragment = voice.copy(bytes = fragmentedAudio)
        val fragmentResponse = client.sendChatUpload(ada, grace, "audio", listOf(fragment))
        assertEquals(HttpStatusCode.Created, fragmentResponse.status, fragmentResponse.bodyAsText())
        val remuxed = GmsJson.decodeFromString<ChatMessage>(fragmentResponse.bodyAsText())
        assertEquals(recorded.attachments, remuxed.attachments)
        assertEquals(listOf("aac", "copy"), conversions)

        val html = ChatTestFile("document.html", "text/html", "<p>Document</p>".encodeToByteArray())
        val fileResponse = client.sendChatUpload(ada, grace, "file", listOf(html), "Document")
        assertEquals(HttpStatusCode.Created, fileResponse.status, fileResponse.bodyAsText())
        val file = GmsJson.decodeFromString<ChatMessage>(fileResponse.bodyAsText())
        assertEquals(ChatMessageType.File, file.type)
        assertEquals("Document", file.body)
        val download = client.get("/users/messages/${file.id}/attachments/0") { gms(grace.accessToken) }
        assertEquals(HttpStatusCode.OK, download.status)
        assertEquals("application/octet-stream", download.headers[HttpHeaders.ContentType])
        assertTrue(download.headers[HttpHeaders.ContentDisposition].orEmpty().startsWith("attachment;"))
        assertEquals("nosniff", download.headers["X-Content-Type-Options"])
        assertContentEquals(html.bytes, download.bodyAsBytes())
    }

    @Test
    fun chatUploadRejectsOversizeStreamWithoutAContentLength() = testApplication {
        application { module(testConfig) }
        val ada = client.login("ada", "secret")
        val grace = client.login("grace", "secret")
        client.befriend(ada, grace)

        val boundary = "tracktalk-test-upload"
        val upload = object : OutgoingContent.WriteChannelContent() {
            override val contentType = ContentType.MultiPart.FormData.withParameter("boundary", boundary)

            override suspend fun writeTo(channel: ByteWriteChannel) {
                channel.writeStringUtf8("--$boundary\r\nContent-Disposition: form-data; name=\"type\"\r\n\r\nvideo\r\n")
                channel.writeStringUtf8(
                    "--$boundary\r\nContent-Disposition: form-data; name=\"clientMessageId\"\r\n\r\n${UUID.randomUUID()}\r\n",
                )
                val block = ByteArray(64 * 1024)
                for (index in 1..2) {
                    channel.writeStringUtf8(
                        "--$boundary\r\nContent-Disposition: form-data; name=\"files\"; filename=\"clip-$index.mp4\"\r\n" +
                            "Content-Type: video/mp4\r\n\r\n",
                    )
                    repeat(26 * 16) { channel.writeFully(block) }
                    channel.writeStringUtf8("\r\n")
                }
                channel.writeStringUtf8("--$boundary--\r\n")
            }
        }
        val response = withTimeout(20_000) {
            client.post("/users/${grace.userId}/messages") {
                header("X-App-Build", "1")
                header(HttpHeaders.Authorization, "Bearer ${ada.accessToken}")
                setBody(upload)
            }
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, response.status, response.bodyAsText())
        val history = client.get("/users/${ada.userId}/messages") { gms(grace.accessToken) }
        assertEquals(emptyList(), GmsJson.decodeFromString<List<ChatMessage>>(history.bodyAsText()))
    }
}

private fun mp4AudioFixture(marker: Int): ByteArray = ByteBuffer.allocate(16)
    .putInt(16).put("ftypM4A ".encodeToByteArray()).putInt(marker).array()

private val testConfig = AppConfig(jwtSecret = "test-secret", bcryptCost = 4)

private suspend fun WebSocketSession.receiveRealtime(timeoutMillis: Long = 5_000): RealtimeEvent =
    withTimeout(timeoutMillis) {
        val frame = assertIs<Frame.Text>(incoming.receive())
        GmsJson.decodeFromString<RealtimeEvent>(frame.readText())
    }

private suspend fun WebSocketSession.receivePresence(timeoutMillis: Long = 5_000): Map<Long, Boolean> =
    assertIs<RealtimeEvent.FriendPresence>(receiveRealtime(timeoutMillis)).data.friends.associate { it.userId to it.online }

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

private data class ChatTestFile(val filename: String, val contentType: String, val bytes: ByteArray)

private suspend fun io.ktor.client.HttpClient.sendChatUpload(
    sender: LoginResponse,
    recipient: LoginResponse,
    type: String,
    files: List<ChatTestFile>,
    caption: String? = null,
    clientMessageId: String = UUID.randomUUID().toString(),
): HttpResponse = post("/users/${recipient.userId}/messages") {
    header("X-App-Build", "1")
    header(HttpHeaders.Authorization, "Bearer ${sender.accessToken}")
    setBody(MultiPartFormDataContent(formData {
        append("type", type)
        append("clientMessageId", clientMessageId)
        caption?.let { append("body", it) }
        files.forEach { file ->
            append("files", file.bytes, Headers.build {
                append(HttpHeaders.ContentType, file.contentType)
                append(HttpHeaders.ContentDisposition, "filename=\"${file.filename}\"")
            })
        }
    }))
}
