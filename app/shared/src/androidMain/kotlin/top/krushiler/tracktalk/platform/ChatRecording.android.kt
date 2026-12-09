package top.krushiler.tracktalk.platform

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AndroidChatRecording private constructor(
    private val recorder: MediaRecorder,
    private val file: File,
) : ChatRecording {
    private val startedAt = SystemClock.elapsedRealtime()
    private val deadline = Runnable { stopRecorder() }
    private var stopped = false
    private var failed = false
    private var cancelled = false
    private var retained = false

    init {
        AndroidChatHandler.postDelayed(deadline, ChatVoiceLimitSeconds * 1_000L)
    }

    override suspend fun finish(): ChatLocalFile? = asChatMediaOperation {
        var finished: ChatLocalFile? = null
        try {
            withContext(Dispatchers.Main.immediate) {
                if (cancelled || retained) return@withContext null
                val heldFor = SystemClock.elapsedRealtime() - startedAt
                stopRecorder()
                val size = file.length()
                if (heldFor < MinimumMillis) {
                    file.delete()
                    return@withContext null
                }
                if (failed || size == 0L) throw ChatMediaException()
                file.asChatLocalFile("voice-message.m4a", "audio/mp4", size).also {
                    retained = true
                    finished = it
                }
            }
        } catch (failure: Throwable) {
            finished?.close()
            cancel()
            throw failure
        }
    }

    override fun cancel() {
        androidChatOnMain {
            cancelled = true
            stopRecorder()
            if (!retained) file.delete()
        }
    }

    private fun stopRecorder() {
        if (stopped) return
        stopped = true
        AndroidChatHandler.removeCallbacks(deadline)
        try {
            recorder.stop()
        } catch (_: RuntimeException) {
            failed = true
        } finally {
            recorder.release()
        }
    }

    companion object {
        private const val MinimumMillis = 250L

        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        fun start(context: Context): AndroidChatRecording {
            val file = File.createTempFile("chat-recording-", ".m4a", context.cacheDir)
            try {
                val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
                try {
                    recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                    recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    recorder.setAudioSamplingRate(24_000)
                    recorder.setAudioChannels(1)
                    recorder.setAudioEncodingBitRate(32_000)
                    recorder.setOutputFile(file.absolutePath)
                    recorder.prepare()
                    recorder.start()
                    return AndroidChatRecording(recorder, file)
                } catch (failure: Throwable) {
                    recorder.release()
                    throw failure
                }
            } catch (failure: Throwable) {
                file.delete()
                throw failure
            }
        }
    }
}

private val AndroidChatHandler = Handler(Looper.getMainLooper())

internal fun androidChatOnMain(action: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) action() else AndroidChatHandler.post(action)
}
