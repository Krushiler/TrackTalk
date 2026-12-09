package top.krushiler.tracktalk.presentation.screens.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.platform.ChatLocalFile
import top.krushiler.tracktalk.platform.ChatMedia
import top.krushiler.tracktalk.platform.ChatVoicePlayback
import top.krushiler.tracktalk.platform.ChatVoicePlayer

class ChatVoiceControllerTest {
    @Test
    fun playsPausesAndSeeksInlineAndClosesPreviousVoice() = runBlocking {
        val media = TestMedia()
        val controller = ChatVoiceController(this, media, load = { byteArrayOf(1) }, onError = { error("Playback failed") })
        val attachment = ChatAttachment(0, "voice.m4a", "audio/mp4", 1)
        val firstMessage = ChatAttachmentAction(1, ChatMessageType.Audio, attachment)
        val secondMessage = firstMessage.copy(messageId = 2)

        try {
            controller.toggle(firstMessage)
            yield()
            val first = media.players.single()
            assertEquals(firstMessage, controller.active)
            assertTrue(controller.playback.isPlaying)

            controller.toggle(firstMessage)
            assertFalse(controller.playback.isPlaying)
            controller.seek(firstMessage, 2500)
            assertEquals(2500L, controller.playback.positionMillis)
            controller.toggle(firstMessage)
            assertTrue(controller.playback.isPlaying)
            assertEquals(1, media.players.size)

            controller.toggle(secondMessage)
            yield()
            assertTrue(first.closed)
            assertEquals(secondMessage, controller.active)
            assertTrue(controller.playback.isPlaying)
        } finally {
            controller.stop()
        }
        assertTrue(media.players.all { it.closed })
        assertNull(controller.active)
    }

    private class TestMedia : ChatMedia {
        val players = mutableListOf<TestPlayer>()

        override suspend fun openVoice(filename: String, contentType: String, bytes: ByteArray): ChatVoicePlayer =
            TestPlayer().also { players.add(it) }

        override suspend fun pick(type: ChatMessageType, remainingCount: Int, remainingBytes: Long): List<ChatLocalFile> =
            error("Unused picker")

        override suspend fun startRecording() = error("Unused recorder")
        override suspend fun thumbnail(bytes: ByteArray) = error("Unused thumbnail decoder")
        override suspend fun play(type: ChatMessageType, filename: String, contentType: String, bytes: ByteArray) =
            error("Unused preview")

        override suspend fun save(filename: String, contentType: String, bytes: ByteArray) = error("Unused file export")
    }

    private class TestPlayer : ChatVoicePlayer {
        private var position = 0L
        private var playing = false
        var closed = false
            private set

        override fun snapshot() = ChatVoicePlayback(position, 5000, playing)

        override suspend fun play() {
            playing = true
        }

        override fun pause() {
            playing = false
        }

        override fun seekTo(positionMillis: Long) {
            position = positionMillis
        }

        override fun close() {
            closed = true
        }
    }
}
