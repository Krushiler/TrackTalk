package top.krushiler.tracktalk.platform

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import java.io.File

internal class ChatVideoTexture(
    context: Context,
    private val file: File,
    private val onReady: (MediaPlayer, Boolean) -> Unit,
    private val onSize: (Int, Int) -> Unit,
    private val onEnd: () -> Unit,
    private val onFocusLost: () -> Unit,
    private val onError: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change < 0 && player?.isPlaying == true) {
            pause()
            onFocusLost()
        }
    }
    private val focus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
    } else {
        null
    }
    private var hasFocus = false
    private var player: MediaPlayer? = null
    private var surface: Surface? = null

    init {
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        try {
            surface = Surface(texture)
            val existing = player
            if (existing != null) {
                existing.setSurface(surface)
                return
            }
            val media = MediaPlayer().also { player = it }
            media.setAudioAttributes(attributes)
            media.setSurface(surface)
            media.setDataSource(file.path)
            media.setOnVideoSizeChangedListener { _, w, h -> onSize(w, h) }
            media.setOnPreparedListener {
                onSize(it.videoWidth, it.videoHeight)
                onReady(it, play())
            }
            media.setOnCompletionListener {
                abandonFocus()
                onEnd()
            }
            media.setOnErrorListener { _, _, _ ->
                onError()
                true
            }
            media.prepareAsync()
        } catch (_: Exception) {
            release()
            onError()
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        player?.setSurface(null)
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    fun play(): Boolean {
        val media = player ?: return false
        if (!requestPlaybackFocus()) return false
        media.start()
        return true
    }

    fun pause() {
        player?.pause()
        abandonFocus()
    }

    fun release() {
        abandonFocus()
        player?.release()
        player = null
        surface?.release()
        surface = null
    }

    @Suppress("DEPRECATION")
    private fun requestPlaybackFocus(): Boolean {
        if (hasFocus) return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focus != null) {
            audio.requestAudioFocus(focus)
        } else {
            audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focus != null) {
            audio.abandonAudioFocusRequest(focus)
        } else {
            audio.abandonAudioFocus(focusListener)
        }
    }
}
