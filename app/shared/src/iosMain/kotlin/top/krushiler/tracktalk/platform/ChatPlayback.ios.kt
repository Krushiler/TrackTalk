@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package top.krushiler.tracktalk.platform

import kotlinx.cinterop.useContents
import org.jetbrains.compose.resources.getString
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.addPeriodicTimeObserverForInterval
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.rate
import platform.AVFoundation.removeTimeObserver
import platform.AVFoundation.seekToTime
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.NSLayoutConstraint
import platform.UIKit.UIAction
import platform.UIKit.UIButton
import platform.UIKit.UIButtonConfiguration
import platform.UIKit.UIColor
import platform.UIKit.UIControlEventValueChanged
import platform.UIKit.UIControlEventTouchDown
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIControlEventTouchUpOutside
import platform.UIKit.UIControlEventTouchCancel
import platform.UIKit.UIImage
import platform.UIKit.UIImageView
import platform.UIKit.UILabel
import platform.UIKit.UIFont
import platform.UIKit.UIStackViewAlignmentCenter
import platform.UIKit.UINavigationController
import platform.UIKit.UIScrollView
import platform.UIKit.UIScrollViewDelegateProtocol
import platform.UIKit.UISlider
import platform.UIKit.UIStackView
import platform.UIKit.UIView
import platform.UIKit.UIViewContentMode
import platform.UIKit.UIViewController
import platform.UIKit.accessibilityLabel
import platform.UIKit.navigationController
import platform.UIKit.setAccessibilityLabel
import platform.UIKit.setIsAccessibilityElement
import platform.UIKit.safeAreaLayoutGuide
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.chat_exit_fullscreen
import tracktalk.app.shared.generated.resources.chat_fullscreen
import tracktalk.app.shared.generated.resources.chat_pause
import tracktalk.app.shared.generated.resources.chat_play
import tracktalk.app.shared.generated.resources.chat_video_progress
import tracktalk.app.shared.generated.resources.chat_zoom_in
import tracktalk.app.shared.generated.resources.chat_zoom_out

internal data class IosPlaybackLabels(
    val zoomIn: String,
    val zoomOut: String,
    val fullscreen: String,
    val exitFullscreen: String,
    val play: String,
    val pause: String,
    val progress: String,
)

internal suspend fun playbackLabels() = IosPlaybackLabels(
    getString(Res.string.chat_zoom_in),
    getString(Res.string.chat_zoom_out),
    getString(Res.string.chat_fullscreen),
    getString(Res.string.chat_exit_fullscreen),
    getString(Res.string.chat_play),
    getString(Res.string.chat_pause),
    getString(Res.string.chat_video_progress),
)

internal class IosChatPlaybackNavigation(viewer: UIViewController) : UINavigationController(rootViewController = viewer) {
    override fun prefersStatusBarHidden() = topViewController?.prefersStatusBarHidden() ?: false
}

internal class IosChatPlayback(
    filename: String,
    image: UIImage?,
    private val player: AVPlayer?,
    private val labels: IosPlaybackLabels,
) : UIViewController(nibName = null, bundle = null) {
    private val video = player?.let(::IosVideoSurface)
    private val mediaView = video ?: UIImageView(image).apply {
        contentMode = UIViewContentMode.UIViewContentModeScaleAspectFit
        setAccessibilityLabel(filename)
        setIsAccessibilityElement(true)
    }
    private val scroll = UIScrollView().apply {
        minimumZoomScale = 1.0
        maximumZoomScale = 4.0
        showsHorizontalScrollIndicator = false
        showsVerticalScrollIndicator = false
        clipsToBounds = true
        bouncesZoom = false
        backgroundColor = UIColor.blackColor
    }
    private val zoomDelegate = object : NSObject(), UIScrollViewDelegateProtocol {
        override fun viewForZoomingInScrollView(scrollView: UIScrollView): UIView = mediaView
        override fun scrollViewDidZoom(scrollView: UIScrollView) = updateZoomButtons()
    }
    private val zoomOut = button("minus", labels.zoomOut) { setZoom(scroll.zoomScale / 1.5) }
    private val zoomIn = button("plus", labels.zoomIn) { setZoom(scroll.zoomScale * 1.5) }
    private val fullscreenButton = player?.let {
        button("arrow.up.left.and.arrow.down.right", labels.fullscreen, ::toggleFullscreen)
    }
    private val playButton = player?.let { button("pause.fill", labels.pause, ::togglePlayback) }
    private val seek = UISlider().apply {
        setAccessibilityLabel(labels.progress)
        setEnabled(false)
    }
    private val time = UILabel().apply {
        textColor = UIColor.whiteColor
        font = UIFont.monospacedDigitSystemFontOfSize(12.0, weight = 0.0)
    }
    private var fullscreen = false
    private var scrubbing = false
    private var ended = false
    private var playbackObserver: Any? = null
    private var endObserver: Any? = null
    private var mediaWidth = 0.0
    private var mediaHeight = 0.0

    init {
        title = filename
    }

    override fun viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor.colorWithRed(16.0 / 255, green = 19.0 / 255, blue = 24.0 / 255, alpha = 1.0)
        val safe = view.safeAreaLayoutGuide
        val zoomBar = UIStackView(arrangedSubviews = listOfNotNull(zoomOut, zoomIn, fullscreenButton)).apply {
            spacing = 6.0
            translatesAutoresizingMaskIntoConstraints = false
        }
        scroll.delegate = zoomDelegate
        scroll.addSubview(mediaView)
        scroll.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(scroll)
        view.addSubview(zoomBar)

        val bottom = if (player != null && playButton != null) {
            val controls = UIStackView(arrangedSubviews = listOf(playButton, seek, time)).apply {
                alignment = UIStackViewAlignmentCenter
                spacing = 12.0
                translatesAutoresizingMaskIntoConstraints = false
            }
            view.addSubview(controls)
            NSLayoutConstraint.activateConstraints(
                listOf(
                    controls.leadingAnchor.constraintEqualToAnchor(safe.leadingAnchor, constant = 12.0),
                    controls.trailingAnchor.constraintEqualToAnchor(safe.trailingAnchor, constant = -12.0),
                    controls.bottomAnchor.constraintEqualToAnchor(safe.bottomAnchor, constant = -8.0),
                    controls.heightAnchor.constraintEqualToConstant(48.0),
                ),
            )
            observePlayback(player)
            controls.topAnchor
        } else {
            safe.bottomAnchor
        }
        NSLayoutConstraint.activateConstraints(
            listOf(
                scroll.topAnchor.constraintEqualToAnchor(safe.topAnchor),
                scroll.leadingAnchor.constraintEqualToAnchor(safe.leadingAnchor),
                scroll.trailingAnchor.constraintEqualToAnchor(safe.trailingAnchor),
                scroll.bottomAnchor.constraintEqualToAnchor(bottom, constant = -8.0),
                zoomBar.topAnchor.constraintEqualToAnchor(scroll.topAnchor, constant = 8.0),
                zoomBar.trailingAnchor.constraintEqualToAnchor(scroll.trailingAnchor, constant = -8.0),
            ),
        )
        updateZoomButtons()
    }

    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        val width = scroll.bounds.useContents { size.width }
        val height = scroll.bounds.useContents { size.height }
        if (width <= 0 || height <= 0 || (width == mediaWidth && height == mediaHeight)) return
        val zoom = scroll.zoomScale
        val oldWidth = mediaWidth
        val oldHeight = mediaHeight
        val centerX = scroll.contentOffset.useContents { x + oldWidth / 2 }
        val centerY = scroll.contentOffset.useContents { y + oldHeight / 2 }
        mediaWidth = width
        mediaHeight = height
        scroll.setZoomScale(1.0, animated = false)
        mediaView.setFrame(CGRectMake(0.0, 0.0, width, height))
        scroll.setContentSize(CGSizeMake(width, height))
        scroll.setZoomScale(zoom, animated = false)
        if (oldWidth > 0 && oldHeight > 0) {
            scroll.contentOffset = CGPointMake(
                (centerX * width / oldWidth - width / 2).coerceIn(0.0, width * (zoom - 1)),
                (centerY * height / oldHeight - height / 2).coerceIn(0.0, height * (zoom - 1)),
            )
        }
    }

    override fun prefersStatusBarHidden() = fullscreen

    fun release() {
        player?.let { currentPlayer -> playbackObserver?.let { currentPlayer.removeTimeObserver(it) } }
        endObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        playbackObserver = null
        endObserver = null
        video?.detach()
    }

    private fun setZoom(value: Double) {
        scroll.setZoomScale(value.coerceIn(1.0, 4.0), animated = true)
    }

    private fun updateZoomButtons() {
        zoomOut.setEnabled(scroll.zoomScale > 1.001)
        zoomIn.setEnabled(scroll.zoomScale < 3.999)
    }

    private fun toggleFullscreen() {
        fullscreen = !fullscreen
        navigationController()?.setNavigationBarHidden(fullscreen, animated = false)
        setNeedsStatusBarAppearanceUpdate()
        navigationController()?.setNeedsStatusBarAppearanceUpdate()
        fullscreenButton?.let {
            updateButton(
                it,
                if (fullscreen) "arrow.down.right.and.arrow.up.left" else "arrow.up.left.and.arrow.down.right",
                if (fullscreen) labels.exitFullscreen else labels.fullscreen,
            )
        }
    }

    private fun togglePlayback() {
        val player = player ?: return
        if (player.rate > 0f) {
            player.pause()
        } else {
            if (ended) {
                player.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
                ended = false
            }
            player.play()
        }
        updatePlaybackControls()
    }

    private fun observePlayback(player: AVPlayer) {
        seek.addAction(UIAction.actionWithHandler { scrubbing = true }, UIControlEventTouchDown)
        seek.addAction(UIAction.actionWithHandler { updateSeek() }, UIControlEventValueChanged)
        seek.addAction(
            UIAction.actionWithHandler {
                scrubbing = false
                updateSeek()
            },
            UIControlEventTouchUpInside or UIControlEventTouchUpOutside or UIControlEventTouchCancel,
        )
        playbackObserver = player.addPeriodicTimeObserverForInterval(
            CMTimeMakeWithSeconds(0.2, 600), dispatch_get_main_queue(),
        ) { updatePlaybackControls() }
        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            AVPlayerItemDidPlayToEndTimeNotification, player.currentItem, NSOperationQueue.mainQueue,
        ) {
            ended = true
            updatePlaybackControls()
        }
    }

    private fun updateSeek() {
        if (scrubbing) return
        val player = player ?: return
        ended = seek.maximumValue > 0 && seek.value >= seek.maximumValue
        player.seekToTime(CMTimeMakeWithSeconds(seek.value.toDouble(), 600))
    }

    private fun updatePlaybackControls() {
        val player = player ?: return
        playButton?.let {
            val playing = player.rate > 0
            val label = if (playing) labels.pause else labels.play
            if (it.accessibilityLabel() != label) updateButton(it, if (playing) "pause.fill" else "play.fill", label)
        }
        val seconds = player.currentItem?.let { CMTimeGetSeconds(it.duration) } ?: return
        if (seconds.isFinite() && seconds > 0) {
            seek.setEnabled(true)
            seek.maximumValue = seconds.toFloat()
            val current = CMTimeGetSeconds(player.currentTime())
            if (current.isFinite()) {
                if (!scrubbing) seek.value = current.toFloat()
                time.text = "${current.displayTime()} / ${seconds.displayTime()}"
            }
        }
    }
}

private fun button(symbol: String, label: String, action: () -> Unit): UIButton {
    val button = UIButton()
    updateButton(button, symbol, label)
    button.addAction(UIAction.actionWithHandler { action() }, platform.UIKit.UIControlEventTouchUpInside)
    button.widthAnchor.constraintEqualToConstant(48.0).active = true
    button.heightAnchor.constraintEqualToConstant(48.0).active = true
    return button
}

private fun updateButton(button: UIButton, symbol: String, label: String) {
    button.configuration = UIButtonConfiguration.filledButtonConfiguration().apply {
        baseForegroundColor = UIColor.whiteColor
        baseBackgroundColor = UIColor.colorWithRed(0.16, green = 0.19, blue = 0.23, alpha = 0.95)
        image = UIImage.systemImageNamed(symbol)
    }
    button.setAccessibilityLabel(label)
}

private class IosVideoSurface(player: AVPlayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    private val videoLayer = AVPlayerLayer.playerLayerWithPlayer(player).apply {
        videoGravity = AVLayerVideoGravityResizeAspect
    }

    init {
        layer.addSublayer(videoLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        videoLayer.frame = bounds
    }

    fun detach() {
        videoLayer.player = null
    }
}

private fun Double.displayTime(): String {
    val seconds = toLong().coerceAtLeast(0)
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
