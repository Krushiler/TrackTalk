package top.krushiler.tracktalk.presentation.screens.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.compose.resources.stringResource
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.presentation.theme.AppIcons
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.chat_attachment_options
import tracktalk.app.shared.generated.resources.chat_download
import tracktalk.app.shared.generated.resources.chat_download_attachment
import tracktalk.app.shared.generated.resources.chat_file_size_kb
import tracktalk.app.shared.generated.resources.chat_file_size_mb
import tracktalk.app.shared.generated.resources.chat_open_attachment
import tracktalk.app.shared.generated.resources.chat_play_video

internal data class ChatAttachmentAction(
    val messageId: Long,
    val type: ChatMessageType,
    val attachment: ChatAttachment,
    val download: Boolean = false,
)

@Composable
internal fun ChatAttachments(
    message: ChatMessage,
    tint: Color,
    active: ChatAttachmentAction?,
    thumbnails: Semaphore,
    loadThumbnail: suspend (ChatAttachment) -> ImageBitmap?,
    onAction: (ChatAttachmentAction) -> Unit,
) {
    Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (attachment in message.attachments) {
            key(attachment.position) {
                val type = message.type
                val action = ChatAttachmentAction(message.id, type, attachment)
                val label = attachment.filename
                val shape = RoundedCornerShape(10.dp)
                val download = stringResource(Res.string.chat_download_attachment, label)
                val preview = when (type) {
                    ChatMessageType.Video -> stringResource(Res.string.chat_play_video, label)
                    ChatMessageType.File -> download
                    else -> stringResource(Res.string.chat_open_attachment, label)
                }
                if (type == ChatMessageType.Image) {
                    val thumbnail by produceState<ImageBitmap?>(null, message.id, attachment) {
                        value = try {
                            thumbnails.withPermit { loadThumbnail(attachment) }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                    }
                    thumbnail?.let {
                        Image(
                            it, contentDescription = label,
                            modifier = Modifier.fillMaxWidth().height(126.dp).clip(shape)
                                .clickable(enabled = active == null, onClickLabel = preview, role = Role.Button) { onAction(action) },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().background(tint.copy(alpha = 0.10f), shape),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = when (type) {
                        ChatMessageType.Image -> AppIcons.gallery
                        ChatMessageType.Video -> AppIcons.play
                        else -> AppIcons.attachFile
                    }
                    Row(
                        Modifier.weight(1f).clip(shape)
                            .clickable(enabled = active == null, onClickLabel = preview, role = Role.Button) {
                                onAction(action)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (type == ChatMessageType.Video) {
                            Box(
                                Modifier.size(36.dp).background(tint.copy(alpha = 0.14f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
                            }
                        } else {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
                        }
                        Column {
                            Text(label, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            if (type == ChatMessageType.File) {
                                val size = if (attachment.size >= 1024 * 1024) {
                                    stringResource(Res.string.chat_file_size_mb, (attachment.size / (1024 * 1024)).toInt())
                                } else {
                                    stringResource(Res.string.chat_file_size_kb, ((attachment.size + 1023) / 1024).toInt())
                                }
                                Text(size, color = tint.copy(alpha = 0.8f), fontSize = 12.sp)
                            }
                        }
                    }
                    ChatAttachmentActions(action, tint, active, onAction)
                }
            }
        }
    }
}

@Composable
internal fun ChatAttachmentActions(
    action: ChatAttachmentAction,
    tint: Color,
    active: ChatAttachmentAction?,
    onAction: (ChatAttachmentAction) -> Unit,
) {
    val download = action.copy(download = true)
    if (active == action || active == download) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
        }
        return
    }

    val filename = action.attachment.filename
    val mediaType = action.attachment.contentType.substringBefore('/').lowercase()
    if (action.type == ChatMessageType.File && mediaType !in listOf("image", "video", "audio")) {
        IconButton(onClick = { onAction(download) }, enabled = active == null) {
            Icon(AppIcons.download, stringResource(Res.string.chat_download_attachment, filename), tint = tint)
        }
        return
    }

    var expanded by remember(action, active) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = active == null) {
            Icon(AppIcons.more, stringResource(Res.string.chat_attachment_options, filename), tint = tint)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.chat_download)) },
                leadingIcon = { Icon(AppIcons.download, contentDescription = null) },
                onClick = {
                    expanded = false
                    onAction(download)
                },
            )
        }
    }
}
