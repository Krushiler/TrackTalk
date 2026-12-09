@file:OptIn(ExperimentalWasmJsInterop::class)

package top.krushiler.tracktalk.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.io.encoding.Base64
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsArray
import kotlin.js.get
import kotlin.js.length
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.stringResource
import top.krushiler.tracktalk.model.ChatMessageType
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.chat_exit_fullscreen
import tracktalk.app.shared.generated.resources.chat_fullscreen
import tracktalk.app.shared.generated.resources.chat_mute
import tracktalk.app.shared.generated.resources.chat_pause
import tracktalk.app.shared.generated.resources.chat_play
import tracktalk.app.shared.generated.resources.chat_unmute
import tracktalk.app.shared.generated.resources.chat_video_progress
import tracktalk.app.shared.generated.resources.chat_zoom_in
import tracktalk.app.shared.generated.resources.chat_zoom_out
import tracktalk.app.shared.generated.resources.close

@Composable
internal actual fun rememberChatMedia(): ChatMedia {
    val dismiss = stringResource(Res.string.close)
    val labels = mapOf(
        "zoomIn" to stringResource(Res.string.chat_zoom_in),
        "zoomOut" to stringResource(Res.string.chat_zoom_out),
        "fullscreen" to stringResource(Res.string.chat_fullscreen),
        "exitFullscreen" to stringResource(Res.string.chat_exit_fullscreen),
        "play" to stringResource(Res.string.chat_play),
        "pause" to stringResource(Res.string.chat_pause),
        "progress" to stringResource(Res.string.chat_video_progress),
        "mute" to stringResource(Res.string.chat_mute),
        "unmute" to stringResource(Res.string.chat_unmute),
    )
    return remember(dismiss, labels) { BrowserChatMedia(dismiss, Json.encodeToString(labels)) }
}

private class BrowserChatMedia(private val dismiss: String, private val labels: String) : ChatMedia {
    override suspend fun pick(
        type: ChatMessageType,
        remainingCount: Int,
        remainingBytes: Long,
    ): List<ChatLocalFile> {
        val accept = when (type) {
            ChatMessageType.Image -> "image/*"
            ChatMessageType.Video -> "video/*"
            ChatMessageType.File -> ""
            else -> throw ChatMediaException()
        }
        val files = awaitBrowser<JsArray<JsAny?>> { success, failure ->
            TrackTalkChatMedia.pick(accept, remainingCount, remainingBytes.toDouble(), success, failure)
        } ?: return emptyList()
        return List(files.length) { index -> (files[index] ?: throw ChatMediaException()).toLocalFile() }
    }

    override suspend fun startRecording(): ChatRecording? {
        val recording = awaitBrowser<JsAny> { success, failure ->
            TrackTalkChatMedia.record(ChatVoiceLimitSeconds, ChatMediaLimitBytes.toDouble(), success, failure)
        } ?: return null
        return BrowserRecording(recording)
    }

    override suspend fun play(type: ChatMessageType, filename: String, contentType: String, bytes: ByteArray) {
        val tag = when (type) {
            ChatMessageType.Image -> "img"
            ChatMessageType.Video -> "video"
            else -> throw ChatMediaException()
        }
        val data = bytes.toBrowserParts()
        awaitBrowser<JsAny> { success, failure ->
            TrackTalkChatMedia.play(tag, filename, contentType, data, dismiss, labels, success, failure)
        }
    }

    override suspend fun openVoice(filename: String, contentType: String, bytes: ByteArray): ChatVoicePlayer {
        val data = bytes.toBrowserParts()
        val player = awaitBrowser<JsAny> { success, failure ->
            TrackTalkChatMedia.openVoice(contentType, data, success, failure)
        } ?: throw ChatMediaException()
        return BrowserVoicePlayer(player)
    }

    override suspend fun save(filename: String, contentType: String, bytes: ByteArray) {
        val data = bytes.toBrowserParts()
        awaitBrowser<JsAny> { success, failure ->
            TrackTalkChatMedia.save(filename, data, success, failure)
        }
    }

    override suspend fun thumbnail(bytes: ByteArray): ImageBitmap? {
        val data = bytes.toBrowserParts()
        val thumbnail = awaitBrowser<JsAny> { success, failure ->
            TrackTalkChatMedia.thumbnail(data, success, failure)
        } ?: return null
        return decodeAvatarBitmap(thumbnail.toBytes())
    }
}

private class BrowserRecording(private val recording: JsAny) : ChatRecording {
    override suspend fun finish(): ChatLocalFile? = awaitBrowser<JsAny> { success, failure ->
        TrackTalkChatMedia.finishRecording(recording, success, failure)
    }?.toLocalFile()

    override fun cancel() = TrackTalkChatMedia.cancelRecording(recording)
}

private class BrowserVoicePlayer(private val player: JsAny) : ChatVoicePlayer {
    override fun snapshot() = ChatVoicePlayback(
        positionMillis = TrackTalkChatMedia.voicePosition(player).toLong(),
        durationMillis = TrackTalkChatMedia.voiceDuration(player).toLong(),
        isPlaying = TrackTalkChatMedia.voiceIsPlaying(player),
    )

    override suspend fun play() {
        awaitBrowser<JsAny> { success, failure -> TrackTalkChatMedia.playVoice(player, success, failure) }
    }

    override fun pause() = TrackTalkChatMedia.pauseVoice(player)

    override fun seekTo(positionMillis: Long) = TrackTalkChatMedia.seekVoice(player, positionMillis.toDouble())

    override fun close() = TrackTalkChatMedia.closeVoice(player)
}

private fun JsAny.toLocalFile(): ChatLocalFile {
    var file: JsAny? = this
    return ChatLocalFile(
        filename = TrackTalkChatMedia.filename(this),
        contentType = TrackTalkChatMedia.contentType(this),
        size = TrackTalkChatMedia.fileSize(this).toLong(),
        read = {
            val handle = file ?: throw ChatMediaException()
            val data = awaitBrowser<JsAny> { success, failure -> TrackTalkChatMedia.read(handle, success, failure) }
            data?.toBytes() ?: throw ChatMediaException()
        },
        close = { file = null },
    )
}

// Text chunks avoid crossing the Wasm to JavaScript boundary once per byte.
private const val CopyChunkSize = 192 * 1024

private suspend fun ByteArray.toBrowserParts(): JsAny {
    val parts = TrackTalkChatMedia.createParts()
    var offset = 0
    while (offset < size) {
        val end = minOf(size, offset + CopyChunkSize)
        TrackTalkChatMedia.appendPart(parts, Base64.encode(this, offset, end))
        offset = end
        yield()
    }
    return parts
}

private suspend fun JsAny.toBytes(): ByteArray {
    val bytes = ByteArray(TrackTalkChatMedia.byteLength(this))
    var offset = 0
    while (offset < bytes.size) {
        val end = minOf(bytes.size, offset + CopyChunkSize)
        Base64.decodeIntoByteArray(TrackTalkChatMedia.encodeChunk(this, offset, end), bytes, offset)
        offset = end
        yield()
    }
    return bytes
}

private suspend fun <T : JsAny> awaitBrowser(
    start: (success: (T?) -> Unit, failure: () -> Unit) -> JsAny,
): T? = suspendCancellableCoroutine { continuation ->
    val operation = start(
        { result -> if (continuation.isActive) continuation.resume(result) },
        { if (continuation.isActive) continuation.resumeWithException(ChatMediaException()) },
    )
    continuation.invokeOnCancellation { TrackTalkChatMedia.cancel(operation) }
}

private external object TrackTalkChatMedia {
    fun cancel(operation: JsAny)
    fun pick(accept: String, count: Int, bytes: Double, success: (JsArray<JsAny?>?) -> Unit, failure: () -> Unit): JsAny
    fun record(seconds: Int, bytes: Double, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun finishRecording(recording: JsAny, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun cancelRecording(recording: JsAny)
    fun filename(file: JsAny): String
    fun contentType(file: JsAny): String
    fun fileSize(file: JsAny): Double
    fun read(file: JsAny, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun byteLength(data: JsAny): Int
    fun encodeChunk(data: JsAny, start: Int, end: Int): String
    fun createParts(): JsAny
    fun appendPart(parts: JsAny, base64: String)
    fun thumbnail(parts: JsAny, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun play(tag: String, filename: String, type: String, parts: JsAny, dismiss: String, labels: String, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun openVoice(type: String, parts: JsAny, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun voicePosition(player: JsAny): Double
    fun voiceDuration(player: JsAny): Double
    fun voiceIsPlaying(player: JsAny): Boolean
    fun playVoice(player: JsAny, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
    fun pauseVoice(player: JsAny)
    fun seekVoice(player: JsAny, positionMillis: Double)
    fun closeVoice(player: JsAny)
    fun save(filename: String, parts: JsAny, success: (JsAny?) -> Unit, failure: () -> Unit): JsAny
}
