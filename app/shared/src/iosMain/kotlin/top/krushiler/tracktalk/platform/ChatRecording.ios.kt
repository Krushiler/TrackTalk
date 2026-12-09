@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package top.krushiler.tracktalk.platform

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.AVEncoderBitRateKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSThread
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

internal class IosChatRecording private constructor(
    private val recorder: AVAudioRecorder,
    private val temporary: IosChatTemporaryFile,
    private val session: AVAudioSession,
    private val previousCategory: String?,
) : ChatRecording {
    private val startedAt = TimeSource.Monotonic.markNow()
    private var stopped = false
    private val notifications = NSNotificationCenter.defaultCenter
    private val background = notifications.addObserverForName(
        UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue,
    ) { cancel() }
    private val interruption = notifications.addObserverForName(
        AVAudioSessionInterruptionNotification, session, NSOperationQueue.mainQueue,
    ) { cancel() }

    override suspend fun finish(): ChatLocalFile? {
        var finished: ChatLocalFile? = null
        try {
            return withContext(Dispatchers.Main.immediate) {
                val heldFor = startedAt.elapsedNow()
                if (!stop()) return@withContext null
                try {
                    if (heldFor < 250.milliseconds) {
                        temporary.close()
                        return@withContext null
                    }
                    val size = iosChatFileSize(temporary.url)
                    if (size <= 0) throw ChatMediaException()
                    temporary.toLocalFile(Filename, "audio/mp4", size).also { finished = it }
                } catch (failure: Throwable) {
                    temporary.close()
                    throw failure
                }
            }
        } catch (failure: Throwable) {
            finished?.close()
            throw failure
        }
    }

    override fun cancel() {
        iosChatOnMain {
            if (stop()) temporary.close()
        }
    }

    private fun stop(): Boolean {
        if (stopped) return false
        stopped = true
        notifications.removeObserver(background)
        notifications.removeObserver(interruption)
        recorder.stop()
        releaseIosAudioSession(session, previousCategory)
        return true
    }

    companion object {
        private const val Filename = "voice-message.m4a"

        fun start(): IosChatRecording {
            val temporary = IosChatTemporaryFile.create(Filename)
            val session = AVAudioSession.sharedInstance()
            val previousCategory = session.category
            try {
                if (!session.setCategory(AVAudioSessionCategoryRecord, error = null)) throw ChatMediaException()
                if (!session.setActive(true, error = null)) throw ChatMediaException()
                val recorder = AVAudioRecorder(
                    temporary.url,
                    mapOf(
                        AVFormatIDKey to kAudioFormatMPEG4AAC.toInt(),
                        AVSampleRateKey to 24_000.0,
                        AVNumberOfChannelsKey to 1,
                        AVEncoderBitRateKey to 32_000,
                    ),
                    error = null,
                )
                if (!recorder.recordForDuration(ChatVoiceLimitSeconds.toDouble())) throw ChatMediaException()
                return IosChatRecording(recorder, temporary, session, previousCategory)
            } catch (failure: Throwable) {
                releaseIosAudioSession(session, previousCategory)
                temporary.close()
                throw failure
            }
        }
    }
}

internal fun releaseIosAudioSession(session: AVAudioSession, previousCategory: String?) {
    session.setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = null)
    if (previousCategory != null) session.setCategory(previousCategory, error = null)
}

internal fun iosChatOnMain(action: () -> Unit) {
    if (NSThread.isMainThread) action() else dispatch_async(dispatch_get_main_queue(), action)
}
