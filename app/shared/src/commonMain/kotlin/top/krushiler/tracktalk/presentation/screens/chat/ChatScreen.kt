package top.krushiler.tracktalk.presentation.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.back
import tracktalk.app.shared.generated.resources.can_see_your_location
import tracktalk.app.shared.generated.resources.chat_download_attachment_error
import tracktalk.app.shared.generated.resources.chat_options
import tracktalk.app.shared.generated.resources.chat_open_attachment_error
import tracktalk.app.shared.generated.resources.chat_play_voice_error
import tracktalk.app.shared.generated.resources.loading
import tracktalk.app.shared.generated.resources.location_hidden_from_them
import tracktalk.app.shared.generated.resources.location_history
import tracktalk.app.shared.generated.resources.retry
import tracktalk.app.shared.generated.resources.say_hello_to
import tracktalk.app.shared.generated.resources.share_your_location
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.platform.formatLocalTime
import top.krushiler.tracktalk.platform.rememberChatMedia
import top.krushiler.tracktalk.presentation.LoadState
import top.krushiler.tracktalk.presentation.navigation.PersonRef
import top.krushiler.tracktalk.presentation.theme.LocalAppColors
import top.krushiler.tracktalk.presentation.theme.AppIcons
import top.krushiler.tracktalk.presentation.widgets.circleClickable
import top.krushiler.tracktalk.presentation.widgets.friendOnlineStatus
import top.krushiler.tracktalk.presentation.widgets.roundedClickable
import top.krushiler.tracktalk.presentation.util.avatarColor
import top.krushiler.tracktalk.presentation.util.displayName
import top.krushiler.tracktalk.presentation.util.initialsOf
import top.krushiler.tracktalk.presentation.widgets.AppAvatar

@Composable
internal fun ChatRoute(
    person: PersonRef,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    viewModel: ChatViewModel = koinViewModel { parametersOf(person) },
) {
    val state by viewModel.uiState.collectAsState()
    ChatScreen(
        state = state,
        viewModel = viewModel,
        onBack = onBack,
        onOpenHistory = onOpenHistory,
    )
}

@Composable
private fun ChatScreen(
    state: ChatUiState,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val media = rememberChatMedia()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        val error = state.error ?: return@LaunchedEffect
        snackbar.showSnackbar(error)
        viewModel.clearError()
    }
    val name = displayName(state.person.username, state.person.login, state.person.userId)
    var optionsOpen by remember { mutableStateOf(false) }
    val thumbnails = remember { Semaphore(2) }
    var activeAttachment by remember { mutableStateOf<ChatAttachmentAction?>(null) }
    val openError = stringResource(Res.string.chat_open_attachment_error)
    val downloadError = stringResource(Res.string.chat_download_attachment_error)
    val voiceError by rememberUpdatedState(stringResource(Res.string.chat_play_voice_error))
    val scope = rememberCoroutineScope()
    val voice = remember(media, viewModel) {
        ChatVoiceController(
            scope,
            media,
            load = { viewModel.loadAttachment(it.messageId, it.attachment) },
            onError = { viewModel.reportError(voiceError) },
        )
    }
    DisposableEffect(voice) { onDispose { voice.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voice.stop() }
    fun openAttachment(action: ChatAttachmentAction) {
        if (activeAttachment == null) {
            voice.stop()
            activeAttachment = action
        }
    }

    LaunchedEffect(activeAttachment, media) {
        val action = activeAttachment ?: return@LaunchedEffect
        val attachment = action.attachment
        val download = action.download || action.type == ChatMessageType.File
        try {
            val bytes = viewModel.loadAttachment(action.messageId, attachment)
            if (download) {
                media.save(attachment.filename, attachment.contentType, bytes)
            } else {
                media.play(action.type, attachment.filename, attachment.contentType, bytes)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            viewModel.reportError(if (download) downloadError else openError)
        } finally {
            activeAttachment = null
        }
    }
    Column(Modifier.fillMaxSize().background(LocalAppColors.current.canvas)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(LocalAppColors.current.surface)
                .statusBarsPadding()
                .padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                AppIcons.chevronLeft,
                contentDescription = stringResource(Res.string.back),
                tint = LocalAppColors.current.primary,
                modifier = Modifier.size(40.dp).circleClickable(onClick = onBack).padding(6.dp),
            )
            AppAvatar(
                initials = initialsOf(name),
                color = avatarColor(state.person.userId),
                imageUrl = state.person.avatarUrl,
                size = 40.dp,
                online = friendOnlineStatus(state.person.userId),
            )
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                Text(name, color = LocalAppColors.current.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                val login = state.person.login
                if (login.isNotBlank() && login != name) {
                    Text("@$login", color = LocalAppColors.current.muted, fontSize = 12.sp)
                }
            }
            Icon(
                AppIcons.more,
                contentDescription = stringResource(Res.string.chat_options),
                tint = LocalAppColors.current.text,
                modifier = Modifier
                    .size(40.dp)
                    .circleClickable {
                        viewModel.ensureSharing()
                        optionsOpen = true
                    }
                    .padding(8.dp),
            )
        }
        if (optionsOpen) {
            ChatOptionsDialog(
                locationShared = state.locationShared,
                updating = state.isUpdatingShare,
                onDismiss = { optionsOpen = false },
                onToggleShare = viewModel::toggleShare,
                onOpenHistory = {
                    optionsOpen = false
                    onOpenHistory()
                },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val messages = state.messages) {
                LoadState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = LocalAppColors.current.primary)
                is LoadState.Failed -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(messages.message, color = LocalAppColors.current.muted)
                    TextButton(onClick = viewModel::refresh) { Text(stringResource(Res.string.retry)) }
                }
                is LoadState.Ready -> if (messages.value.isEmpty()) {
                    Text(
                        stringResource(Res.string.say_hello_to, name),
                        modifier = Modifier.align(Alignment.Center),
                        color = LocalAppColors.current.muted,
                    )
                } else {
                    MessageList(messages.value, state.isLoadingMore, state.lastSentMessageId, viewModel::loadMore) { message ->
                        Bubble(message, incoming = message.senderId == state.person.userId) { tint ->
                            if (message.type == ChatMessageType.Audio) {
                                val action = ChatAttachmentAction(message.id, message.type, message.attachments.first())
                                ChatVoiceMessage(action, voice, tint, activeAttachment, ::openAttachment)
                            } else {
                                ChatAttachments(
                                    message, tint, activeAttachment, thumbnails,
                                    loadThumbnail = { attachment ->
                                        media.thumbnail(viewModel.loadAttachment(message.id, attachment))
                                    },
                                    onAction = ::openAttachment,
                                )
                            }
                        }
                    }
                }
            }
        }
        ChatComposer(state, media, viewModel, onRecordingStart = voice::stop)
        SnackbarHost(snackbar)
    }
}

@Composable
private fun MessageList(
    messages: List<ChatMessage>,
    loadingMore: Boolean,
    lastSentMessageId: Long?,
    onLoadMore: () -> Unit,
    itemContent: @Composable (ChatMessage) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(lastSentMessageId) {
        if (lastSentMessageId != null) listState.animateScrollToItem(0)
    }
    val nearOlder = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= messages.lastIndex - 2 } == true
    LaunchedEffect(nearOlder, messages.size) {
        if (nearOlder) onLoadMore()
    }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(messages.size, key = { messages[it].id }) { index ->
            val message = messages[index]
            itemContent(message)
        }
        if (loadingMore) {
            item {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = LocalAppColors.current.primary)
                }
            }
        }
    }
}

@Composable
private fun Bubble(message: ChatMessage, incoming: Boolean, attachments: @Composable (Color) -> Unit) {
    val tint = if (incoming) LocalAppColors.current.text else Color.White
    val shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (incoming) 4.dp else 16.dp,
        bottomEnd = if (incoming) 16.dp else 4.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 0.dp),
        horizontalAlignment = if (incoming) Alignment.Start else Alignment.End,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .background(if (incoming) LocalAppColors.current.surface else LocalAppColors.current.primary, shape)
                .then(if (incoming) Modifier.border(1.dp, LocalAppColors.current.border, shape) else Modifier)
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
        ) {
            if (message.attachments.isNotEmpty()) attachments(tint)
            if (message.body.isNotEmpty()) {
                Text(
                    message.body,
                    modifier = Modifier.padding(top = if (message.attachments.isEmpty()) 0.dp else 6.dp),
                    color = tint,
                    fontSize = 15.sp,
                )
            }
            Text(
                formatLocalTime(message.createdAt.toEpochMilliseconds()),
                modifier = Modifier.align(Alignment.End).padding(top = 4.dp),
                color = if (incoming) LocalAppColors.current.slate400 else Color.White.copy(alpha = 0.7f),
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun ChatOptionsDialog(
    locationShared: Boolean?,
    updating: Boolean,
    onDismiss: () -> Unit,
    onToggleShare: (Boolean) -> Unit,
    onOpenHistory: () -> Unit,
) {
    val colors = LocalAppColors.current
    val shared = locationShared == true
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surface)
                .padding(top = 20.dp, bottom = 8.dp),
        ) {
            Text(
                stringResource(Res.string.chat_options),
                modifier = Modifier.padding(horizontal = 20.dp),
                color = colors.text,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (shared) colors.primarySoft else colors.hairline),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.locationOnOutlined,
                        contentDescription = null,
                        tint = if (shared) colors.primary else colors.muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(
                        stringResource(Res.string.share_your_location),
                        color = colors.text,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                    )
                    Text(
                        stringResource(
                            when (locationShared) {
                                null -> Res.string.loading
                                true -> Res.string.can_see_your_location
                                false -> Res.string.location_hidden_from_them
                            },
                        ),
                        modifier = Modifier.padding(top = 2.dp),
                        color = colors.muted,
                        fontSize = 12.sp,
                    )
                }
                if (locationShared == null || updating) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 12.dp).size(22.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                } else {
                    Switch(checked = shared, onCheckedChange = onToggleShare)
                }
            }
            HorizontalDivider(color = colors.hairline)
            Row(
                Modifier
                    .fillMaxWidth()
                    .roundedClickable(shape = RoundedCornerShape(0.dp), onClick = onOpenHistory)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.hairline),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.route, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
                }
                Text(
                    stringResource(Res.string.location_history),
                    modifier = Modifier.weight(1f).padding(start = 14.dp),
                    color = colors.text,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                )
                Icon(AppIcons.chevronRight, contentDescription = null, tint = colors.slate300, modifier = Modifier.size(18.dp))
            }
        }
    }
}
