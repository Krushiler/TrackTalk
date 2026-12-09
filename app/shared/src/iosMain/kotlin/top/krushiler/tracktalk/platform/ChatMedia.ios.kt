@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package top.krushiler.tracktalk.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioApplication
import platform.AVFAudio.AVAudioApplicationRecordPermissionGranted
import platform.AVFAudio.AVAudioApplicationRecordPermissionUndetermined
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.currentItem
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.Foundation.NSItemProvider
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCompatible
import platform.PhotosUI.PHPickerConfigurationSelectionOrdered
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIAction
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIBarButtonItem
import platform.UIKit.UIBarButtonSystemItem
import platform.UIKit.UIBarStyleBlack
import platform.UIKit.UIColor
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UINavigationBarAppearance
import platform.UIKit.UIPresentationController
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.UIKit.navigationItem
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeImage
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.UniformTypeIdentifiers.UTTypeMovie
import platform.UniformTypeIdentifiers.conformsToType
import platform.darwin.NSObject
import top.krushiler.tracktalk.model.ChatMessageType

@Composable
internal actual fun rememberChatMedia(): ChatMedia = IosChatMedia

private object IosChatMedia : ChatMedia {
    private var requestingMicrophone = false
    private var recording: IosChatRecording? = null
    private var voicePlayback: IosChatVoicePlayer? = null

    override suspend fun pick(
        type: ChatMessageType,
        remainingCount: Int,
        remainingBytes: Long,
    ): List<ChatLocalFile> = iosChatOperation {
        if (remainingCount <= 0 || remainingBytes <= 0) throw ChatMediaException()
        when (type) {
            ChatMessageType.Image, ChatMessageType.Video -> pickMedia(type, remainingCount, remainingBytes)
            ChatMessageType.File -> pickFile(remainingBytes)
            else -> throw ChatMediaException()
        }
    }

    private suspend fun pickMedia(type: ChatMessageType, limit: Int, bytes: Long): List<ChatLocalFile> {
        val results = withContext(Dispatchers.Main.immediate) {
            val configuration = PHPickerConfiguration().apply {
                filter = if (type == ChatMessageType.Image) PHPickerFilter.imagesFilter else PHPickerFilter.videosFilter
                selection = PHPickerConfigurationSelectionOrdered
                selectionLimit = limit.toLong()
                preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCompatible
            }
            awaitPicker(PHPickerViewController(configuration)).filterIsInstance<PHPickerResult>()
        }
        if (results.size > limit) throw ChatMediaException()
        val selected = mutableListOf<ChatLocalFile>()
        val expected = if (type == ChatMessageType.Image) UTTypeImage else UTTypeMovie
        var budget = bytes
        try {
            for (result in results) {
                val file = loadPhoto(result.itemProvider, expected, budget)
                selected.add(file)
                budget -= file.size
            }
            return selected
        } catch (failure: Throwable) {
            selected.forEach { it.close() }
            throw failure
        }
    }

    private suspend fun loadPhoto(provider: NSItemProvider, expected: UTType, budget: Long): ChatLocalFile {
        if (budget <= 0) throw ChatMediaException()
        val offered = provider.registeredTypeIdentifiers.filterIsInstance<String>()
            .mapNotNull { UTType.typeWithIdentifier(it) }
            .firstOrNull { it.conformsToType(expected) && it.preferredMIMEType != null }
            ?: expected
        return suspendCancellableCoroutine { continuation ->
            val progress = provider.loadFileRepresentationForTypeIdentifier(offered.identifier) { source, error ->
                if (!continuation.isActive) return@loadFileRepresentationForTypeIdentifier
                try {
                    if (source == null || error != null) throw ChatMediaException()
                    val urlType = UTType.typeWithFilenameExtension(source.pathExtension.orEmpty())
                    val actual = urlType?.takeIf { it.conformsToType(expected) } ?: offered
                    val mime = actual.preferredMIMEType ?: throw ChatMediaException()
                    val extension = source.pathExtension.orEmpty().ifBlank { actual.preferredFilenameExtension.orEmpty() }
                    val suggested = provider.suggestedName ?: source.lastPathComponent ?: "attachment"
                    val filename = if (extension.isBlank() || suggested.endsWith(".$extension", ignoreCase = true)) {
                        suggested
                    } else {
                        "$suggested.$extension"
                    }
                    val file = stageIosChatFile(source, filename, mime, budget)
                    continuation.resume(file) { _, staged, _ -> staged.close() }
                } catch (failure: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                }
            }
            continuation.invokeOnCancellation { progress.cancel() }
        }
    }

    private suspend fun pickFile(budget: Long): List<ChatLocalFile> {
        val source = withContext(Dispatchers.Main.immediate) {
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem), asCopy = true)
            awaitPicker(picker).filterIsInstance<NSURL>().firstOrNull()
        } ?: return emptyList()
        var staged: ChatLocalFile? = null
        try {
            return withContext(Dispatchers.IO) {
                val accessed = source.startAccessingSecurityScopedResource()
                try {
                    val filename = source.lastPathComponent ?: "attachment"
                    val contentType = UTType.typeWithFilenameExtension(source.pathExtension.orEmpty())?.preferredMIMEType
                        ?: "application/octet-stream"
                    listOf(stageIosChatFile(source, filename, contentType, budget).also { staged = it })
                } finally {
                    if (accessed) source.stopAccessingSecurityScopedResource()
                }
            }
        } catch (failure: Throwable) {
            staged?.close()
            throw failure
        }
    }

    override suspend fun startRecording(): ChatRecording? = iosChatOperation {
        var starting: IosChatRecording? = null
        try {
            withContext(Dispatchers.Main.immediate) {
                requireIosChatForeground()
                when (AVAudioApplication.sharedInstance.recordPermission) {
                    AVAudioApplicationRecordPermissionGranted -> {
                        recording?.cancel()
                        voicePlayback?.pause()
                        IosChatRecording.start().also {
                            starting = it
                            recording = it
                        }
                    }
                    AVAudioApplicationRecordPermissionUndetermined -> {
                        if (!requestingMicrophone && !requestMicrophone()) throw ChatMediaException()
                        null
                    }
                    else -> throw ChatMediaException()
                }
            }
        } catch (failure: Throwable) {
            starting?.cancel()
            throw failure
        }
    }

    private suspend fun requestMicrophone(): Boolean = suspendCancellableCoroutine { continuation ->
        requestingMicrophone = true
        AVAudioApplication.requestRecordPermissionWithCompletionHandler { granted ->
            iosChatOnMain {
                requestingMicrophone = false
                if (continuation.isActive) continuation.resume(granted)
            }
        }
    }

    override suspend fun thumbnail(bytes: ByteArray): ImageBitmap? =
        withContext(Dispatchers.Default) { iosChatThumbnail(bytes, 480)?.toChatImageBitmap() }

    override suspend fun play(type: ChatMessageType, filename: String, contentType: String, bytes: ByteArray) {
        iosChatOperation {
            when (type) {
                ChatMessageType.Image -> {
                    val image = withContext(Dispatchers.Default) { iosChatThumbnail(bytes, 2048) } ?: throw ChatMediaException()
                    withContext(Dispatchers.Main.immediate) {
                        val viewer = IosChatPlayback(filename, image, null, playbackLabels())
                        presentPlayback(viewer)
                    }
                }
                ChatMessageType.Video -> {
                    val extension = UTType.typeWithMIMEType(contentType)?.preferredFilenameExtension
                    val playbackName = extension?.let { "attachment.$it" } ?: filename
                    withTemporaryBytes(playbackName, bytes) { source ->
                        withContext(Dispatchers.Main.immediate) { playFile(source, filename) }
                    }
                }
                else -> throw ChatMediaException()
            }
        }
    }

    private suspend fun playFile(source: NSURL, filename: String) {
        requireIosChatForeground()
        voicePlayback?.pause()
        val session = AVAudioSession.sharedInstance()
        val previousCategory = session.category
        if (!session.setCategory(AVAudioSessionCategoryPlayback, error = null)) throw ChatMediaException()
        try {
            if (!session.setActive(true, error = null)) throw ChatMediaException()
            val player = AVPlayer.playerWithURL(source)
            val viewer = IosChatPlayback(filename, null, player, playbackLabels())
            try {
                presentPlayback(viewer, player)
            } finally {
                player.pause()
                viewer.release()
            }
        } finally {
            releaseIosAudioSession(session, previousCategory)
        }
    }

    override suspend fun openVoice(filename: String, contentType: String, bytes: ByteArray): ChatVoicePlayer =
        iosChatOperation {
            val extension = when (contentType) {
                "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
                "audio/mp4", "audio/x-m4a" -> "m4a"
                else -> UTType.typeWithMIMEType(contentType)?.preferredFilenameExtension
            }
            val temporary = createTemporaryBytes(extension?.let { "voice.$it" } ?: filename, bytes)
            var opened: IosChatVoicePlayer? = null
            try {
                withContext(Dispatchers.Main.immediate) {
                    requireIosChatForeground()
                    voicePlayback?.close()
                    IosChatVoicePlayer.open(temporary) {
                        if (voicePlayback === opened) voicePlayback = null
                    }.also {
                        opened = it
                        voicePlayback = it
                    }
                }
            } catch (failure: Throwable) {
                if (opened == null) temporary.close() else opened?.close()
                throw failure
            }
        }

    override suspend fun save(filename: String, contentType: String, bytes: ByteArray) {
        iosChatOperation {
            withTemporaryBytes(filename, bytes) { url ->
                withContext(Dispatchers.Main.immediate) {
                    awaitPicker(UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true))
                }
            }
        }
    }

    private suspend fun <T> withTemporaryBytes(filename: String, bytes: ByteArray, action: suspend (NSURL) -> T): T {
        val file = createTemporaryBytes(filename, bytes)
        try {
            return action(file.url)
        } finally {
            file.close()
        }
    }

    private suspend fun createTemporaryBytes(filename: String, bytes: ByteArray): IosChatTemporaryFile {
        var temporary: IosChatTemporaryFile? = null
        try {
            return withContext(Dispatchers.IO) {
                IosChatTemporaryFile.create(filename).also {
                    temporary = it
                    it.write(bytes)
                }
            }
        } catch (failure: Throwable) {
            temporary?.close()
            throw failure
        }
    }
}

private suspend fun awaitPicker(controller: UIViewController): List<*> = suspendCancellableCoroutine { continuation ->
    val presenter = requireIosChatPresenter()
    val delegate = IosChatPickerDelegate { result ->
        if (continuation.isActive) continuation.resume(result)
    }
    when (controller) {
        is PHPickerViewController -> controller.delegate = delegate
        is UIDocumentPickerViewController -> controller.delegate = delegate
    }
    controller.presentationController?.delegate = delegate
    continuation.invokeOnCancellation {
        iosChatOnMain {
            delegate.discard()
            controller.dismissViewControllerAnimated(false, null)
        }
    }
    presenter.presentViewController(controller, animated = true, completion = null)
}

private class IosChatPickerDelegate(private var callback: ((List<*>) -> Unit)?) : NSObject(),
    PHPickerViewControllerDelegateProtocol,
    UIDocumentPickerDelegateProtocol,
    UIAdaptivePresentationControllerDelegateProtocol {

    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        picker.dismissViewControllerAnimated(true) { complete(didFinishPicking) }
    }

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        complete(didPickDocumentsAtURLs)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        complete(emptyList<Any>())
    }

    override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
        complete(emptyList<Any>())
    }

    fun discard() {
        callback = null
    }

    private fun complete(results: List<*>) {
        val completion = callback
        discard()
        completion?.invoke(results)
    }
}

private suspend fun presentPlayback(controller: UIViewController, player: AVPlayer? = null) {
    val presenter = requireIosChatPresenter()
    suspendCancellableCoroutine { continuation ->
        val backgroundColor = UIColor.colorWithRed(16.0 / 255, green = 19.0 / 255, blue = 24.0 / 255, alpha = 1.0)
        val viewer = controller
        val navigation = IosChatPlaybackNavigation(viewer).apply {
            modalPresentationStyle = UIModalPresentationFullScreen
            overrideUserInterfaceStyle = UIUserInterfaceStyle.UIUserInterfaceStyleDark
            val appearance = UINavigationBarAppearance().apply {
                configureWithOpaqueBackground()
                this.backgroundColor = backgroundColor
                shadowColor = UIColor.clearColor
                titleTextAttributes = mapOf(NSForegroundColorAttributeName to UIColor.whiteColor)
            }
            navigationBar.apply {
                barStyle = UIBarStyleBlack
                tintColor = UIColor.whiteColor
                standardAppearance = appearance
                scrollEdgeAppearance = appearance
                compactAppearance = appearance
            }
        }
        val notifications = NSNotificationCenter.defaultCenter
        val delegate = IosPlaybackDelegate()
        var closing = false
        var playbackFailed = false
        val close = {
            if (!closing) {
                closing = true
                player?.pause()
                navigation.dismissViewControllerAnimated(true, delegate::clear)
            }
        }
        val background = notifications.addObserverForName(
            UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue,
        ) { close() }
        val playbackError = player?.currentItem?.let { item ->
            notifications.addObserverForName(
                AVPlayerItemFailedToPlayToEndTimeNotification, item, NSOperationQueue.mainQueue,
            ) {
                if (!closing) {
                    playbackFailed = true
                    close()
                }
            }
        }
        delegate.onFinish = {
            notifications.removeObserver(background)
            playbackError?.let { notifications.removeObserver(it) }
            if (continuation.isActive) {
                if (playbackFailed) continuation.resumeWithException(ChatMediaException())
                else continuation.resume(Unit)
            }
        }
        navigation.presentationController?.delegate = delegate
        viewer.navigationItem.rightBarButtonItem = UIBarButtonItem(
            barButtonSystemItem = UIBarButtonSystemItem.UIBarButtonSystemItemClose,
            primaryAction = UIAction.actionWithHandler { close() },
        )
        continuation.invokeOnCancellation {
            iosChatOnMain {
                navigation.presentationController?.delegate = null
                navigation.dismissViewControllerAnimated(false, null)
                delegate.clear()
            }
        }
        presenter.presentViewController(navigation, animated = true) {
            if (continuation.isActive && !closing) player?.play()
        }
    }
}

private class IosPlaybackDelegate : NSObject(), UIAdaptivePresentationControllerDelegateProtocol {
    var onFinish: (() -> Unit)? = null

    override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
        clear()
    }

    fun clear() {
        val completion = onFinish
        onFinish = null
        completion?.invoke()
    }
}

private fun requireIosChatPresenter(): UIViewController {
    requireIosChatForeground()
    val application = UIApplication.sharedApplication
    val root = application.connectedScenes.filterIsInstance<UIWindowScene>()
        .firstOrNull { it.activationState == UISceneActivationStateForegroundActive }
        ?.keyWindow?.rootViewController
        ?: throw ChatMediaException()
    var presenter = root
    while (true) {
        presenter = presenter.presentedViewController ?: return presenter
    }
}

internal fun requireIosChatForeground() {
    if (UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateActive) {
        throw ChatMediaException()
    }
}

private suspend fun <T> iosChatOperation(block: suspend () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: ChatMediaException) {
    throw failure
} catch (_: Exception) {
    throw ChatMediaException()
}
