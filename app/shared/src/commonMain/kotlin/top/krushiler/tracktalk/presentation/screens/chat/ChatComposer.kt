package top.krushiler.tracktalk.presentation.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.platform.ChatLocalFile
import top.krushiler.tracktalk.platform.ChatMedia
import top.krushiler.tracktalk.platform.ChatMediaLimitBytes
import top.krushiler.tracktalk.platform.ChatMediaLimitCount
import top.krushiler.tracktalk.platform.ChatRecording
import top.krushiler.tracktalk.platform.ChatVoiceLimitSeconds
import top.krushiler.tracktalk.presentation.theme.AppIcons
import top.krushiler.tracktalk.presentation.theme.LocalAppColors
import top.krushiler.tracktalk.presentation.widgets.circleClickable
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.chat_attach
import tracktalk.app.shared.generated.resources.chat_discard_voice
import tracktalk.app.shared.generated.resources.chat_file
import tracktalk.app.shared.generated.resources.chat_hold_to_record
import tracktalk.app.shared.generated.resources.chat_images
import tracktalk.app.shared.generated.resources.chat_message_hint
import tracktalk.app.shared.generated.resources.chat_pick_error
import tracktalk.app.shared.generated.resources.chat_record_error
import tracktalk.app.shared.generated.resources.chat_recording_time
import tracktalk.app.shared.generated.resources.chat_remove_attachment
import tracktalk.app.shared.generated.resources.chat_send
import tracktalk.app.shared.generated.resources.chat_send_attachment_error
import tracktalk.app.shared.generated.resources.chat_videos
import tracktalk.app.shared.generated.resources.chat_voice_message
import tracktalk.app.shared.generated.resources.retry

@Composable
internal fun ChatComposer(
    state: ChatUiState,
    media: ChatMedia,
    viewModel: ChatViewModel,
    onRecordingStart: () -> Unit,
) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val pickError = stringResource(Res.string.chat_pick_error)
    val recordError = stringResource(Res.string.chat_record_error)
    val sendError = stringResource(Res.string.chat_send_attachment_error)
    var pickerOpen by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var hold by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var captureJob by remember { mutableStateOf<Job?>(null) }
    var capturing by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableStateOf(0) }
    val voiceDraft = state.attachmentType == ChatMessageType.Audio
    val hasDraft = state.draft.isNotBlank() || state.attachments.isNotEmpty()
    val remainingBytes = ChatMediaLimitBytes - state.attachments.sumOf { it.size }
    val canAttach = !state.isSending && !picking && hold == null && remainingBytes > 0 &&
        state.attachments.size < ChatMediaLimitCount && state.attachmentType != ChatMessageType.File && !voiceDraft

    fun cancelHold() {
        hold?.complete(false)
        captureJob?.cancel()
    }

    fun finishHold(send: Boolean) {
        if (send && capturing) hold?.complete(true) else cancelHold()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { cancelHold() }
    DisposableEffect(media) { onDispose { cancelHold() } }
    LaunchedEffect(capturing) {
        elapsedSeconds = 0
        while (capturing && elapsedSeconds < ChatVoiceLimitSeconds) {
            delay(1000)
            elapsedSeconds += 1
        }
    }

    fun startHold() {
        if (hasDraft || state.isSending || picking || hold != null) return
        val released = CompletableDeferred<Boolean>()
        hold = released
        captureJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var recording: ChatRecording? = null
            var finished: ChatLocalFile? = null
            try {
                onRecordingStart()
                val activeRecording = media.startRecording() ?: return@launch
                recording = activeRecording
                val start = TimeSource.Monotonic.markNow()
                capturing = true
                val shouldSend = withTimeoutOrNull(ChatVoiceLimitSeconds * 1000L) { released.await() }
                if (shouldSend == false || start.elapsedNow() < 500.milliseconds) return@launch
                finished = activeRecording.finish()
                recording = null
                if (shouldSend == null && !released.await()) return@launch
                val file = finished ?: return@launch
                finished = null
                viewModel.addAttachments(ChatMessageType.Audio, listOf(file))
                viewModel.send(sendError)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                viewModel.reportError(recordError)
            } finally {
                recording?.cancel()
                finished?.close?.invoke()
                capturing = false
                hold = null
            }
        }
    }

    fun pick(type: ChatMessageType) {
        pickerOpen = false
        picking = true
        val count = if (type == ChatMessageType.File) 1 else ChatMediaLimitCount - state.attachments.size
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                viewModel.addAttachments(type, media.pick(type, count, remainingBytes))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                viewModel.reportError(pickError)
            } finally {
                picking = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().background(colors.surface)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (voiceDraft) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.microphone, contentDescription = null, tint = colors.primary)
                Text(
                    stringResource(Res.string.chat_voice_message),
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    color = colors.text,
                )
                if (state.isSending) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = { viewModel.removeAttachment(state.attachments.single()) }) {
                        Text(stringResource(Res.string.chat_discard_voice))
                    }
                    TextButton(onClick = { viewModel.send(sendError) }) { Text(stringResource(Res.string.retry)) }
                }
            }
            return@Column
        }
        if (state.attachments.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (file in state.attachments) {
                    Row(
                        Modifier.background(colors.inputFill, RoundedCornerShape(12.dp)).padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            file.filename, Modifier.widthIn(max = 170.dp), color = colors.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        )
                        IconButton({ viewModel.removeAttachment(file) }, enabled = !state.isSending, modifier = Modifier.size(36.dp)) {
                            Icon(AppIcons.close, stringResource(Res.string.chat_remove_attachment, file.filename), tint = colors.muted)
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconButton(onClick = { pickerOpen = true }, enabled = canAttach) {
                    Icon(AppIcons.attachFile, stringResource(Res.string.chat_attach), tint = if (canAttach) colors.primary else colors.muted)
                }
                DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                    for ((type, label) in listOf(
                        ChatMessageType.Image to Res.string.chat_images,
                        ChatMessageType.Video to Res.string.chat_videos,
                        ChatMessageType.File to Res.string.chat_file,
                    )) {
                        if (state.attachmentType == null || state.attachmentType == type) {
                            DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { pick(type) })
                        }
                    }
                }
            }
            BasicTextField(
                value = state.draft,
                onValueChange = viewModel::updateDraft,
                enabled = hold == null && !picking && !state.isSending,
                modifier = Modifier.weight(1f).background(colors.inputFill, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
                cursorBrush = SolidColor(colors.primary),
                maxLines = 4,
                decorationBox = { field ->
                    Box {
                        if (state.draft.isEmpty() || capturing) {
                            val seconds = (elapsedSeconds % 60).toString().padStart(2, '0')
                            val hint = if (capturing) stringResource(
                                Res.string.chat_recording_time, "${elapsedSeconds / 60}:$seconds",
                            ) else stringResource(Res.string.chat_message_hint)
                            Text(hint, color = colors.muted, fontSize = 15.sp)
                        }
                        field()
                    }
                },
            )
            Box(
                Modifier.padding(start = 8.dp).size(48.dp)
                    .background(if (capturing) colors.primary.copy(alpha = 0.75f) else colors.primary, RoundedCornerShape(14.dp))
                    .then(
                        if (hasDraft || state.isSending) {
                            Modifier.circleClickable(enabled = !picking && !state.isSending) { viewModel.send(sendError) }
                        } else {
                            Modifier.voiceButton(!picking, ::startHold, ::finishHold)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (state.isSending || picking) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                } else if (hasDraft) {
                    Icon(AppIcons.send, stringResource(Res.string.chat_send), tint = Color.White, modifier = Modifier.size(18.dp))
                } else {
                    Icon(AppIcons.microphone, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun Modifier.voiceButton(enabled: Boolean, start: () -> Unit, finish: (Boolean) -> Unit): Modifier {
    val label = stringResource(Res.string.chat_hold_to_record)
    val begin by rememberUpdatedState(start)
    val end by rememberUpdatedState(finish)
    var holdingKey by remember { mutableStateOf(false) }
    return semantics {
        role = Role.Button
        contentDescription = label
    }
        .onFocusChanged {
            if (!it.isFocused && holdingKey) {
                holdingKey = false
                end(false)
            }
        }
        .onKeyEvent { event ->
            if (!enabled || (event.key != Key.Enter && event.key != Key.Spacebar)) return@onKeyEvent false
            when (event.type) {
                KeyEventType.KeyDown -> if (!holdingKey) {
                    holdingKey = true
                    begin()
                }
                KeyEventType.KeyUp -> if (holdingKey) {
                    holdingKey = false
                    end(true)
                }
            }
            true
        }
        .focusable(enabled)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown().consume()
                begin()
                var released = false
                try {
                    val up = waitForUpOrCancellation()
                    up?.consume()
                    released = up != null
                } finally {
                    end(released)
                }
            }
        }
}
