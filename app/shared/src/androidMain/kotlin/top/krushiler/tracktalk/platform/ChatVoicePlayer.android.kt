package top.krushiler.tracktalk.platform

import android.media.MediaPlayer
import android.os.Build
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal class AndroidChatVoicePlayer private constructor(
    private val player: MediaPlayer,
    private val file: File,
    private val requireForeground: () -> Unit,
    private val onClose: () -> Unit,
) : ChatVoicePlayer {
    private var state = ChatVoicePlayback()
    private var closed = false
    private var failed = false

    override fun snapshot(): ChatVoicePlayback {
        if (!closed && !failed) {
            state = try {
                ChatVoicePlayback(
                    positionMillis = player.currentPosition.toLong().coerceAtLeast(0),
                    durationMillis = player.duration.toLong().coerceAtLeast(0),
                    isPlaying = player.isPlaying,
                )
            } catch (_: IllegalStateException) {
                failed = true
                state.copy(isPlaying = false)
            }
        }
        return state
    }

    override suspend fun play() = asChatMediaOperation {
        withContext(Dispatchers.Main.immediate) {
            requireForeground()
            if (closed || failed) throw ChatMediaException()
            player.start()
        }
    }

    override fun pause() {
        androidChatOnMain {
            if (!closed && !failed && snapshot().isPlaying) {
                applyTransport { player.pause() }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun seekTo(positionMillis: Long) {
        androidChatOnMain {
            if (closed || failed) return@androidChatOnMain
            val position = positionMillis.coerceIn(0L, snapshot().durationMillis)
            if (failed) return@androidChatOnMain
            applyTransport {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    player.seekTo(position, MediaPlayer.SEEK_CLOSEST)
                } else {
                    player.seekTo(position.toInt())
                }
            }
        }
    }

    override fun close() {
        androidChatOnMain {
            if (closed) return@androidChatOnMain
            closed = true
            state = state.copy(isPlaying = false)
            try {
                player.release()
            } finally {
                file.delete()
                onClose()
            }
        }
    }

    private fun applyTransport(action: () -> Unit) {
        try {
            action()
        } catch (_: IllegalStateException) {
            failed = true
            state = state.copy(isPlaying = false)
        }
    }

    companion object {
        suspend fun open(file: File, requireForeground: () -> Unit, onClose: () -> Unit): AndroidChatVoicePlayer {
            val player = MediaPlayer()
            val voice = AndroidChatVoicePlayer(player, file, requireForeground, onClose)
            try {
                file.inputStream().use { player.setDataSource(it.fd) }
                suspendCancellableCoroutine { continuation ->
                    player.setOnPreparedListener {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    player.setOnErrorListener { _, _, _ ->
                        voice.failed = true
                        voice.state = voice.state.copy(isPlaying = false)
                        if (continuation.isActive) continuation.resumeWithException(ChatMediaException())
                        true
                    }
                    player.prepareAsync()
                }
                player.setOnPreparedListener(null)
                return voice
            } catch (failure: Throwable) {
                voice.close()
                throw failure
            }
        }
    }
}
