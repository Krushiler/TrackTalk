package top.krushiler.tracktalk.platform

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlin.math.min
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import top.krushiler.tracktalk.presentation.theme.AppIcons
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.chat_exit_fullscreen
import tracktalk.app.shared.generated.resources.chat_fullscreen
import tracktalk.app.shared.generated.resources.chat_pause
import tracktalk.app.shared.generated.resources.chat_play
import tracktalk.app.shared.generated.resources.chat_video_progress
import tracktalk.app.shared.generated.resources.chat_zoom_in
import tracktalk.app.shared.generated.resources.chat_zoom_out
import tracktalk.app.shared.generated.resources.close

private val ViewerColors = darkColorScheme(
    background = Color(0xFF101318),
    onBackground = Color(0xFFF2F4F7),
    surface = Color(0xFF20252E),
    onSurface = Color(0xFFF2F4F7),
    secondaryContainer = Color(0xFF2A303A),
    onSecondaryContainer = Color(0xFFF2F4F7),
    primary = Color(0xFFB5CBFF),
)

@Composable
internal fun ChatPlaybackLayout(filename: String, fullscreen: Boolean, onClose: () -> Unit, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ViewerColors) {
        Column(
            Modifier.fillMaxSize().background(ViewerColors.background).safeDrawingPadding().padding(if (fullscreen) 0.dp else 12.dp),
        ) {
            if (!fullscreen) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        filename,
                        modifier = Modifier.weight(1f),
                        color = ViewerColors.onBackground,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FilledTonalIconButton(onClick = onClose, modifier = Modifier.size(48.dp), shape = CircleShape) {
                        Icon(AppIcons.close, contentDescription = stringResource(Res.string.close))
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
internal fun ChatImagePlayback(bitmap: Bitmap, filename: String) {
    val zoom = remember { MediaZoom() }
    ZoomStage(zoom, IntSize(bitmap.width, bitmap.height)) {
        Image(
            remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = filename,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
internal fun ChatVideoPlayback(file: File, fullscreen: Boolean, toggleFullscreen: () -> Unit, onError: () -> Unit) {
    val fail by rememberUpdatedState(onError)
    val zoom = remember { MediaZoom() }
    var mediaSize by remember { mutableStateOf(IntSize.Zero) }
    var texture by remember { mutableStateOf<ChatVideoTexture?>(null) }
    var video by remember { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var scrubPosition by remember { mutableFloatStateOf(-1f) }

    LaunchedEffect(playing, video) {
        val player = video ?: return@LaunchedEffect
        while (playing) {
            position = player.currentPosition.coerceIn(0, duration)
            delay(200)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ZoomStage(
            zoom, mediaSize,
            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(if (fullscreen) 0.dp else 16.dp)),
            fullscreen = fullscreen,
            toggleFullscreen = toggleFullscreen,
        ) {
            val scale = zoom.scale
            val offset = zoom.offset
            val viewport = zoom.viewport
            val fitted = zoom.fitted
            AndroidView(
                factory = { context ->
                    ChatVideoTexture(
                        context, file,
                        onReady = { player, started ->
                            video = player
                            duration = player.duration.coerceAtLeast(0)
                            ready = true
                            playing = started
                        },
                        onSize = { width, height -> mediaSize = IntSize(width, height) },
                        onEnd = {
                            position = duration
                            playing = false
                            ended = true
                        },
                        onFocusLost = {
                            position = video?.currentPosition?.coerceIn(0, duration) ?: position
                            playing = false
                        },
                        onError = { fail() },
                    ).also { texture = it }
                },
                modifier = Modifier.fillMaxSize(),
                onReset = null,
                onRelease = { it.release() },
                update = { texture ->
                    if (viewport.width > 0 && viewport.height > 0) {
                        texture.setTransform(Matrix().apply {
                            setScale(
                                fitted.x * scale / viewport.width, fitted.y * scale / viewport.height,
                                viewport.width / 2f, viewport.height / 2f,
                            )
                            postTranslate(offset.x, offset.y)
                        })
                    }
                },
            )
            if (!ready) CircularProgressIndicator()
        }
        val seekLabel = stringResource(Res.string.chat_video_progress)
        Row(
            Modifier.fillMaxWidth().padding(if (fullscreen) 8.dp else 0.dp).background(ViewerColors.surface, RoundedCornerShape(20.dp)).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(
                enabled = ready,
                onClick = {
                    video?.let { player ->
                        if (playing) {
                            texture?.pause()
                            position = player.currentPosition.coerceIn(0, duration)
                            playing = false
                        } else {
                            if (ended) {
                                player.seekTo(0)
                                ended = false
                            }
                            playing = texture?.play() == true
                        }
                    }
                },
            ) {
                Icon(
                    if (playing) AppIcons.pause else AppIcons.play,
                    contentDescription = stringResource(if (playing) Res.string.chat_pause else Res.string.chat_play),
                )
            }
            Slider(
                value = if (scrubPosition >= 0f) scrubPosition else position.toFloat(),
                onValueChange = { scrubPosition = it },
                onValueChangeFinished = {
                    if (scrubPosition >= 0f) {
                        position = scrubPosition.toInt()
                        ended = position >= duration
                        video?.seekTo(position)
                        scrubPosition = -1f
                    }
                },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                enabled = duration > 0,
                modifier = Modifier.weight(1f).semantics { contentDescription = seekLabel },
            )
            if (duration > 0) {
                val shownPosition = if (scrubPosition >= 0f) scrubPosition.toInt() else position
                Text(
                    "${shownPosition.videoTime()} / ${duration.videoTime()}",
                    color = ViewerColors.onSurface,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun Int.videoTime(): String {
    val seconds = this / 1_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

private class MediaZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var viewport by mutableStateOf(IntSize.Zero)
        private set
    var fitted by mutableStateOf(Offset.Zero)
        private set

    fun resize(viewport: IntSize, media: IntSize) {
        this.viewport = viewport
        fitted = if (media.width > 0 && media.height > 0) {
            val fit = min(viewport.width.toFloat() / media.width, viewport.height.toFloat() / media.height)
            Offset(media.width * fit, media.height * fit)
        } else {
            Offset.Zero
        }
        transform(1f)
    }

    fun transform(factor: Float, focus: Offset = center, pan: Offset = Offset.Zero) {
        val next = (scale * factor).coerceIn(1f, 4f)
        val delta = focus - center
        val ratio = next / scale
        val shifted = (offset - delta) * ratio + delta + pan
        scale = next
        val limitX = ((fitted.x * next - viewport.width) / 2).coerceAtLeast(0f)
        val limitY = ((fitted.y * next - viewport.height) / 2).coerceAtLeast(0f)
        offset = Offset(shifted.x.coerceIn(-limitX, limitX), shifted.y.coerceIn(-limitY, limitY))
    }

    private val center get() = Offset(viewport.width / 2f, viewport.height / 2f)
}

@Composable
private fun ZoomStage(
    zoom: MediaZoom,
    mediaSize: IntSize,
    modifier: Modifier = Modifier.fillMaxSize(),
    fullscreen: Boolean = false,
    toggleFullscreen: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    LaunchedEffect(mediaSize) { zoom.resize(zoom.viewport, mediaSize) }
    Box(
        modifier.clipToBounds().background(Color.Black)
            .onSizeChanged { zoom.resize(it, mediaSize) }
            .pointerInput(zoom) {
                detectTransformGestures { focus, pan, scale, _ -> zoom.transform(scale, focus, pan) }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
        Row(
            Modifier.align(Alignment.TopEnd).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilledTonalIconButton(onClick = { zoom.transform(1 / 1.5f) }, enabled = zoom.scale > 1f) {
                Icon(AppIcons.remove, stringResource(Res.string.chat_zoom_out))
            }
            FilledTonalIconButton(onClick = { zoom.transform(1.5f) }, enabled = zoom.scale < 4f && mediaSize != IntSize.Zero) {
                Icon(AppIcons.add, stringResource(Res.string.chat_zoom_in))
            }
            if (toggleFullscreen != null) {
                FilledTonalIconButton(onClick = toggleFullscreen) {
                    Icon(
                        if (fullscreen) AppIcons.fullscreenExit else AppIcons.fullscreen,
                        stringResource(if (fullscreen) Res.string.chat_exit_fullscreen else Res.string.chat_fullscreen),
                    )
                }
            }
        }
    }
}
