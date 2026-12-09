@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package top.krushiler.tracktalk.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.darwin.NSObject

internal class IosChatVoicePlayer private constructor(
    private val player: AVAudioPlayer,
    private val file: IosChatTemporaryFile,
    private val onClose: () -> Unit,
) : ChatVoicePlayer {
    private val session = AVAudioSession.sharedInstance()
    private val notifications = NSNotificationCenter.defaultCenter
    private val durationMillis = (player.duration * 1_000).toLong().coerceAtLeast(0)
    private var previousCategory: String? = null
    private var audioActive = false
    private var closed = false
    private var failed = false
    private var reachedEnd = false

    private val delegate = object : NSObject(), AVAudioPlayerDelegateProtocol {
        override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) {
            iosChatOnMain {
                reachedEnd = successfully
                failed = !successfully
                releaseAudio()
            }
        }

        override fun audioPlayerDecodeErrorDidOccur(player: AVAudioPlayer, error: NSError?) {
            iosChatOnMain {
                failed = true
                releaseAudio()
            }
        }
    }
    private val background = notifications.addObserverForName(
        UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue,
    ) { pause() }
    private val interruption = notifications.addObserverForName(
        AVAudioSessionInterruptionNotification, session, NSOperationQueue.mainQueue,
    ) { pause() }

    init {
        player.delegate = delegate
    }

    override fun snapshot(): ChatVoicePlayback {
        if (closed) return ChatVoicePlayback(durationMillis = durationMillis)
        val position = if (reachedEnd) durationMillis else (player.currentTime * 1_000).toLong()
        return ChatVoicePlayback(position.coerceIn(0L, durationMillis), durationMillis, !failed && player.playing)
    }

    override suspend fun play() {
        withContext(Dispatchers.Main.immediate) {
            requireIosChatForeground()
            if (closed || failed) throw ChatMediaException()
            if (reachedEnd) {
                player.currentTime = 0.0
                reachedEnd = false
            }
            activateAudio()
            if (!player.play()) {
                releaseAudio()
                throw ChatMediaException()
            }
        }
    }

    override fun pause() {
        iosChatOnMain {
            if (closed) return@iosChatOnMain
            player.pause()
            releaseAudio()
        }
    }

    override fun seekTo(positionMillis: Long) {
        iosChatOnMain {
            if (closed || failed) return@iosChatOnMain
            val position = positionMillis.coerceIn(0L, durationMillis)
            reachedEnd = position == durationMillis
            player.currentTime = position / 1_000.0
            if (reachedEnd) pause()
        }
    }

    override fun close() {
        iosChatOnMain {
            if (closed) return@iosChatOnMain
            closed = true
            notifications.removeObserver(background)
            notifications.removeObserver(interruption)
            player.delegate = null
            player.stop()
            releaseAudio()
            file.close()
            onClose()
        }
    }

    private fun activateAudio() {
        if (audioActive) return
        previousCategory = session.category
        if (!session.setCategory(AVAudioSessionCategoryPlayback, error = null)) throw ChatMediaException()
        if (!session.setActive(true, error = null)) {
            releaseIosAudioSession(session, previousCategory)
            throw ChatMediaException()
        }
        audioActive = true
    }

    private fun releaseAudio() {
        if (!audioActive) return
        audioActive = false
        releaseIosAudioSession(session, previousCategory)
    }

    companion object {
        fun open(file: IosChatTemporaryFile, onClose: () -> Unit): IosChatVoicePlayer {
            val player = AVAudioPlayer(contentsOfURL = file.url, error = null)
            if (!player.prepareToPlay() || player.duration <= 0.0) throw ChatMediaException()
            return IosChatVoicePlayer(player, file, onClose)
        }
    }
}
