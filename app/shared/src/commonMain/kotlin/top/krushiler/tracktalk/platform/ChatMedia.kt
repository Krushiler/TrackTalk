package top.krushiler.tracktalk.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import top.krushiler.tracktalk.model.ChatMessageType

internal const val ChatMediaLimitBytes = 50L * 1024 * 1024
internal const val ChatMediaLimitCount = 10
internal const val ChatVoiceLimitSeconds = 300

internal class ChatLocalFile(
    val filename: String,
    val contentType: String,
    val size: Long,
    val read: suspend () -> ByteArray,
    val close: () -> Unit = {},
)

internal interface ChatRecording {
    suspend fun finish(): ChatLocalFile?
    fun cancel()
}

internal data class ChatVoicePlayback(
    val positionMillis: Long = 0,
    val durationMillis: Long = 0,
    val isPlaying: Boolean = false,
)

internal interface ChatVoicePlayer {
    fun snapshot(): ChatVoicePlayback
    suspend fun play()
    fun pause()
    fun seekTo(positionMillis: Long)
    /** Stops playback and releases the source. Safe to call more than once. */
    fun close()
}

internal class ChatMediaException : Exception()

internal interface ChatMedia {
    suspend fun pick(type: ChatMessageType, remainingCount: Int, remainingBytes: Long): List<ChatLocalFile>
    suspend fun startRecording(): ChatRecording?
    suspend fun thumbnail(bytes: ByteArray): ImageBitmap?
    suspend fun play(type: ChatMessageType, filename: String, contentType: String, bytes: ByteArray)
    suspend fun openVoice(filename: String, contentType: String, bytes: ByteArray): ChatVoicePlayer
    suspend fun save(filename: String, contentType: String, bytes: ByteArray)
}

@Composable
internal expect fun rememberChatMedia(): ChatMedia
