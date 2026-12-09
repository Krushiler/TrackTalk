package top.krushiler.tracktalk.presentation.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import top.krushiler.tracktalk.platform.ChatMedia
import top.krushiler.tracktalk.platform.ChatVoicePlayback
import top.krushiler.tracktalk.platform.ChatVoicePlayer
import top.krushiler.tracktalk.presentation.theme.AppIcons
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.chat_pause_voice
import tracktalk.app.shared.generated.resources.chat_play_voice
import tracktalk.app.shared.generated.resources.chat_voice_message
import tracktalk.app.shared.generated.resources.chat_voice_progress

@Stable
internal class ChatVoiceController(
    private val scope: CoroutineScope,
    private val media: ChatMedia,
    private val load: suspend (ChatAttachmentAction) -> ByteArray,
    private val onError: () -> Unit,
) {
    var active by mutableStateOf<ChatAttachmentAction?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var playback by mutableStateOf(ChatVoicePlayback())
        private set

    private var generation = 0
    private var session: Job? = null
    private var command: Job? = null
    private var player: ChatVoicePlayer? = null

    fun toggle(action: ChatAttachmentAction) {
        if (active == action) {
            val ready = player ?: return
            if (loading || command?.isActive == true) return
            val current = generation
            command = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (ready.snapshot().isPlaying) ready.pause() else ready.play()
                    if (generation == current) playback = ready.snapshot()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    fail(current)
                }
            }
            return
        }

        stop()
        val current = generation
        active = action
        loading = true
        session = scope.launch {
            var opened: ChatVoicePlayer? = null
            try {
                val file = action.attachment
                val ready = media.openVoice(file.filename, file.contentType, load(action))
                opened = ready
                if (generation != current) return@launch
                player = ready
                ready.play()
                if (generation == current) loading = false
                while (generation == current) {
                    playback = ready.snapshot()
                    delay(200)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                fail(current)
            } finally {
                opened?.close()
            }
        }
    }

    fun seek(action: ChatAttachmentAction, positionMillis: Long) {
        if (active != action || loading) return
        val ready = player ?: return
        try {
            ready.seekTo(positionMillis.coerceIn(0, playback.durationMillis))
            playback = ready.snapshot()
        } catch (_: Exception) {
            fail(generation)
        }
    }

    fun stop() {
        generation += 1
        command?.cancel()
        player?.close()
        session?.cancel()
        command = null
        session = null
        player = null
        active = null
        loading = false
        playback = ChatVoicePlayback()
    }

    private fun fail(current: Int) {
        if (generation != current) return
        stop()
        onError()
    }
}

@Composable
internal fun ChatVoiceMessage(
    action: ChatAttachmentAction,
    voice: ChatVoiceController,
    tint: Color,
    activeAttachment: ChatAttachmentAction?,
    onAttachmentAction: (ChatAttachmentAction) -> Unit,
) {
    val enabled = activeAttachment == null
    val active = voice.active == action
    val playing = if (active) voice.playback else ChatVoicePlayback()
    val loading = active && voice.loading
    var selectedPosition by remember(action, active) { mutableStateOf<Float?>(null) }
    val duration = playing.durationMillis.coerceAtLeast(0)
    val progressLabel = stringResource(Res.string.chat_voice_progress)
    Row(
        Modifier.width(250.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { voice.toggle(action) },
            enabled = enabled && !loading,
            modifier = Modifier.size(44.dp).background(tint.copy(alpha = 0.13f), CircleShape),
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(20.dp), color = tint, strokeWidth = 2.dp)
            } else {
                val label = if (playing.isPlaying) Res.string.chat_pause_voice else Res.string.chat_play_voice
                Icon(
                    if (playing.isPlaying) AppIcons.pause else AppIcons.play,
                    contentDescription = stringResource(label),
                    tint = tint,
                )
            }
        }
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            Text(stringResource(Res.string.chat_voice_message), color = tint, fontSize = 14.sp)
            Slider(
                value = selectedPosition ?: playing.positionMillis.toFloat().coerceIn(0f, duration.toFloat()),
                onValueChange = { selectedPosition = it },
                onValueChangeFinished = {
                    selectedPosition?.let { voice.seek(action, it.toLong()) }
                    selectedPosition = null
                },
                valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                enabled = enabled && duration > 0 && !loading,
                modifier = Modifier.height(30.dp).semantics { contentDescription = progressLabel },
                colors = SliderDefaults.colors(
                    thumbColor = tint,
                    activeTrackColor = tint,
                    inactiveTrackColor = tint.copy(alpha = 0.27f),
                    disabledThumbColor = tint.copy(alpha = 0.60f),
                    disabledInactiveTrackColor = tint.copy(alpha = 0.27f),
                ),
            )
            val position = (selectedPosition?.toLong() ?: playing.positionMillis).voiceTime()
            Text(
                if (duration > 0) "$position / ${duration.voiceTime()}" else position,
                color = tint.copy(alpha = 0.85f),
                fontSize = 11.sp,
            )
        }
        ChatAttachmentActions(action, tint, activeAttachment, onAttachmentAction)
    }
}

private fun Long.voiceTime(): String {
    val seconds = coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
