package top.krushiler.tracktalk.feature.chat

import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import top.krushiler.tracktalk.config.AppConfig
import top.krushiler.tracktalk.di.serverModules
import top.krushiler.tracktalk.dto.LoginRequest
import top.krushiler.tracktalk.feature.auth.AuthService
import top.krushiler.tracktalk.feature.friendship.FriendshipService
import top.krushiler.tracktalk.feature.realtime.RealtimeBusEvent
import top.krushiler.tracktalk.feature.realtime.RealtimeEventBus
import top.krushiler.tracktalk.http.ApiException
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessageType

class ChatUploadStorageTest {
    @Test
    fun failedSecondUploadCleansUpObjectsAndCanBeRetried() = runBlocking {
        withTimeout(10_000) {
            val storage = FailingChatStorage()
            val config = AppConfig(jwtSecret = "test-secret", bcryptCost = 4)
            val application = koinApplication {
                modules(serverModules(config) + module { single<ChatAttachmentStorage> { storage } })
            }
            val file = Files.createTempFile("tracktalk-chat-test-", ".tmp")
            try {
                val bytes = byteArrayOf(1, 2, 3)
                Files.write(file, bytes)
                val auth = application.koin.get<AuthService>()
                val first = auth.login(LoginRequest("ada", "secret"))
                val second = auth.login(LoginRequest("grace", "secret"))
                val friendships = application.koin.get<FriendshipService>()
                friendships.request(first.userId, second.login)
                friendships.accept(second.userId, first.userId)
                val attachments = List(2) { position ->
                    StagedChatAttachment(
                        ChatAttachment(position, "clip-$position.mp4", "video/mp4", bytes.size.toLong()),
                        file,
                        MessageDigest.getInstance("SHA-256").digest(bytes),
                    )
                }
                val upload = ChatUpload(ChatMessageType.Video, "Clips", UUID.randomUUID().toString(), attachments)
                val chat = application.koin.get<ChatService>()
                val failure = assertFailsWith<ApiException> { chat.sendUpload(first.userId, second.userId, upload) }
                assertEquals(HttpStatusCode.ServiceUnavailable, failure.status)
                assertTrue(storage.keys.isEmpty())
                assertTrue(chat.list(first.userId, second.userId, beforeId = null, limit = 50).isEmpty())

                storage.fail = false
                val events = application.koin.get<RealtimeEventBus>().stream
                val event = async(start = CoroutineStart.UNDISPATCHED) {
                    events.filterIsInstance<RealtimeBusEvent.ChatMessageReceived>().first()
                }
                val message = chat.sendUpload(first.userId, second.userId, upload)
                assertEquals(message.id, event.await().messageId)
                assertEquals(2, storage.keys.size)
                assertEquals(listOf(message), chat.list(first.userId, second.userId, beforeId = null, limit = 50))
            } finally {
                Files.deleteIfExists(file)
                application.close()
            }
        }
    }

    private class FailingChatStorage : ChatAttachmentStorage {
        val keys = mutableSetOf<String>()
        var fail = true

        override suspend fun put(key: String, file: Path, size: Long, contentType: String) {
            keys.add(key)
            if (fail && keys.size == 2) throw IOException("Storage unavailable")
        }

        override fun open(key: String, range: LongRange?): InputStream? = null

        override fun delete(key: String) {
            keys.remove(key)
        }
    }
}
