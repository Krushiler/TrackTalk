package top.krushiler.tracktalk.platform

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import top.krushiler.tracktalk.model.ChatMessageType

private lateinit var chatMedia: AndroidChatMedia

internal fun installChatMedia(activity: ComponentActivity) {
    chatMedia = AndroidChatMedia(activity)
}

@Composable
internal actual fun rememberChatMedia(): ChatMedia = chatMedia

private class AndroidChatMedia(private val activity: ComponentActivity) : ChatMedia {
    private var waitingForDocument: CancellableContinuation<Intent?>? = null
    private var waitingForPermission: CancellableContinuation<Boolean>? = null
    private var recording: AndroidChatRecording? = null
    private var playback: Dialog? = null
    private var voicePlayback: AndroidChatVoicePlayer? = null

    private val documentLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val waiting = waitingForDocument
        waitingForDocument = null
        waiting?.takeIf { it.isActive }?.resume(result.data.takeIf { result.resultCode == Activity.RESULT_OK })
    }

    private val microphoneLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val waiting = waitingForPermission
        waitingForPermission = null
        waiting?.takeIf { it.isActive }?.resume(granted)
    }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                recording?.cancel()
                playback?.dismiss()
                voicePlayback?.pause()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                voicePlayback?.close()
                waitingForDocument?.cancel()
                waitingForPermission?.cancel()
                waitingForDocument = null
                waitingForPermission = null
            }
        })
    }

    override suspend fun pick(
        type: ChatMessageType,
        remainingCount: Int,
        remainingBytes: Long,
    ): List<ChatLocalFile> = asChatMediaOperation {
        if (remainingCount <= 0 || remainingBytes <= 0L) throw ChatMediaException()
        val mimeType = when (type) {
            ChatMessageType.Image -> "image/*"
            ChatMessageType.Video -> "video/*"
            ChatMessageType.File -> "*/*"
            else -> throw ChatMediaException()
        }
        val selectionLimit = if (type == ChatMessageType.File) 1 else remainingCount
        val result = selectDocument(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            this.type = mimeType
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, selectionLimit > 1)
        }) ?: return@asChatMediaOperation emptyList()
        val clips = result.clipData
        val uris = if (clips == null) {
            listOfNotNull(result.data)
        } else {
            if (clips.itemCount > selectionLimit) throw ChatMediaException()
            List(clips.itemCount) { clips.getItemAt(it).uri }.filterNotNull().distinct()
        }
        val selected = mutableListOf<ChatLocalFile>()
        try {
            withContext(Dispatchers.IO) {
                var budget = remainingBytes
                for (uri in uris) {
                    ensureActive()
                    val file = stage(uri, budget, mimeType.substringBefore('*'))
                    selected.add(file)
                    budget -= file.size
                }
            }
            selected
        } catch (failure: Throwable) {
            selected.forEach { it.close() }
            throw failure
        }
    }

    private suspend fun stage(uri: Uri, budget: Long, mimePrefix: String): ChatLocalFile {
        if (budget <= 0L) throw ChatMediaException()
        val resolver = activity.contentResolver
        val filename = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "attachment"
        val declared = resolver.getType(uri)?.takeUnless { it == "application/octet-stream" }
        val extension = filename.substringAfterLast('.', "").lowercase()
        val mimeType = declared ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
        if (!mimeType.startsWith(mimePrefix, ignoreCase = true)) throw ChatMediaException()
        val file = File.createTempFile("chat-attachment-", ".tmp", activity.cacheDir)
        try {
            val input = resolver.openInputStream(uri) ?: throw ChatMediaException()
            val size = input.use { stream ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var written = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = stream.read(buffer)
                        if (read == -1) break
                        if (read > budget - written) throw ChatMediaException()
                        output.write(buffer, 0, read)
                        written += read
                    }
                    written
                }
            }
            if (size == 0L) throw ChatMediaException()
            return file.asChatLocalFile(filename, mimeType, size)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    override suspend fun startRecording(): ChatRecording? = asChatMediaOperation {
        var starting: AndroidChatRecording? = null
        try {
            withContext(Dispatchers.Main.immediate) {
                requireForeground()
                if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    if (waitingForPermission != null) return@withContext null
                    if (!requestMicrophone()) throw ChatMediaException()
                    return@withContext null
                }
                recording?.cancel()
                voicePlayback?.pause()
                val newRecording = AndroidChatRecording.start(activity)
                starting = newRecording
                recording = newRecording
                newRecording
            }
        } catch (failure: Throwable) {
            starting?.cancel()
            throw failure
        }
    }

    private suspend fun requestMicrophone(): Boolean = suspendCancellableCoroutine { continuation ->
        waitingForPermission = continuation
        try {
            microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } catch (failure: Exception) {
            waitingForPermission = null
            continuation.resumeWithException(failure)
        }
    }

    override suspend fun play(type: ChatMessageType, filename: String, contentType: String, bytes: ByteArray) {
        asChatMediaOperation {
            when (type) {
                ChatMessageType.Image -> showImage(filename, bytes)
                ChatMessageType.Video -> {
                    var temporary: File? = null
                    try {
                        val file = withContext(Dispatchers.IO) {
                            File.createTempFile("chat-playback-", ".tmp", activity.cacheDir).also {
                                temporary = it
                                it.writeBytes(bytes)
                            }
                        }
                        voicePlayback?.pause()
                        presentPlayback(filename) { fullscreen, toggleFullscreen, fail ->
                            ChatVideoPlayback(file, fullscreen, toggleFullscreen, fail)
                        }
                    } finally {
                        temporary?.delete()
                    }
                }
                else -> throw ChatMediaException()
            }
        }
    }

    override suspend fun thumbnail(bytes: ByteArray): ImageBitmap? =
        withContext(Dispatchers.Default) { decodeChatImage(bytes, 480)?.asImageBitmap() }

    private suspend fun showImage(filename: String, bytes: ByteArray) {
        val bitmap = withContext(Dispatchers.Default) { decodeChatImage(bytes, 2048) } ?: throw ChatMediaException()
        presentPlayback(filename) { _, _, _ -> ChatImagePlayback(bitmap, filename) }
    }

    override suspend fun openVoice(filename: String, contentType: String, bytes: ByteArray): ChatVoicePlayer =
        asChatMediaOperation {
            var temporary: File? = null
            var opened: AndroidChatVoicePlayer? = null
            try {
                val file = withContext(Dispatchers.IO) {
                    File.createTempFile("chat-voice-playback-", ".tmp", activity.cacheDir).also {
                        temporary = it
                        it.writeBytes(bytes)
                    }
                }
                withContext(Dispatchers.Main.immediate) {
                    requireForeground()
                    voicePlayback?.close()
                    AndroidChatVoicePlayer.open(file, ::requireForeground) {
                        if (voicePlayback === opened) voicePlayback = null
                    }.also {
                        opened = it
                        voicePlayback = it
                    }
                }
            } catch (failure: Throwable) {
                opened?.close()
                temporary?.delete()
                throw failure
            }
        }

    private suspend fun presentPlayback(
        filename: String,
        content: @Composable (fullscreen: Boolean, toggleFullscreen: () -> Unit, onError: () -> Unit) -> Unit,
    ): Unit = withContext(Dispatchers.Main.immediate) {
        requireForeground()
        playback?.dismiss()
        val dialog = ComponentDialog(activity, android.R.style.Theme_Material_NoActionBar)
        val window = checkNotNull(dialog.window)
        WindowCompat.enableEdgeToEdge(window)
        val insets = WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        var fullscreen by mutableStateOf(false)
        fun toggleFullscreen() {
            fullscreen = !fullscreen
            val bars = WindowInsetsCompat.Type.systemBars()
            if (fullscreen) insets.hide(bars) else insets.show(bars)
        }
        dialog.onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (fullscreen) toggleFullscreen() else dialog.dismiss()
            }
        })
        val view = ComposeView(dialog.context)
        try {
            suspendCancellableCoroutine { continuation ->
                dialog.setOnDismissListener {
                    if (continuation.isActive) continuation.resume(Unit)
                }
                view.setContent {
                    ChatPlaybackLayout(filename, fullscreen, onClose = dialog::dismiss) {
                        content(fullscreen, ::toggleFullscreen) {
                            if (continuation.isActive) continuation.resumeWithException(ChatMediaException())
                        }
                    }
                }
                dialog.setContentView(view)
                dialog.show()
                window.setLayout(MATCH_PARENT, MATCH_PARENT)
                playback = dialog
            }
        } finally {
            if (playback === dialog) playback = null
            dialog.setOnDismissListener(null)
            view.disposeComposition()
            dialog.dismiss()
        }
    }

    override suspend fun save(filename: String, contentType: String, bytes: ByteArray) {
        asChatMediaOperation {
            val uri = selectDocument(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = contentType
                putExtra(Intent.EXTRA_TITLE, filename)
            })?.data ?: return@asChatMediaOperation
            withContext(Dispatchers.IO) {
                try {
                    val output = activity.contentResolver.openOutputStream(uri) ?: throw ChatMediaException()
                    output.use { stream ->
                        var offset = 0
                        while (offset < bytes.size) {
                            ensureActive()
                            val count = minOf(DEFAULT_BUFFER_SIZE, bytes.size - offset)
                            stream.write(bytes, offset, count)
                            offset += count
                        }
                    }
                } catch (failure: Throwable) {
                    runCatching { DocumentsContract.deleteDocument(activity.contentResolver, uri) }
                    throw failure
                }
            }
        }
    }

    private suspend fun selectDocument(intent: Intent): Intent? = withContext(Dispatchers.Main.immediate) {
        requireForeground()
        if (waitingForDocument != null) throw ChatMediaException()
        suspendCancellableCoroutine { continuation ->
            waitingForDocument = continuation
            try {
                documentLauncher.launch(intent)
            } catch (failure: Exception) {
                waitingForDocument = null
                continuation.resumeWithException(failure)
            }
        }
    }

    private fun requireForeground() {
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) throw ChatMediaException()
    }
}

private fun decodeChatImage(bytes: ByteArray, maxDimension: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth < 1 || options.outHeight < 1) return null
    options.inSampleSize = 1
    val largestDimension = maxOf(options.outWidth, options.outHeight)
    while (largestDimension / options.inSampleSize > maxDimension) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

internal fun File.asChatLocalFile(filename: String, contentType: String, size: Long): ChatLocalFile =
    ChatLocalFile(
        filename = filename,
        contentType = contentType,
        size = size,
        read = { withContext(Dispatchers.IO) { readBytes() } },
        close = { delete() },
    )

internal suspend fun <T> asChatMediaOperation(block: suspend () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: ChatMediaException) {
    throw failure
} catch (_: Exception) {
    throw ChatMediaException()
}
