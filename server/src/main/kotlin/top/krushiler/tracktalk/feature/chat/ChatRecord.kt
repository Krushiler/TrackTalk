package top.krushiler.tracktalk.feature.chat

import kotlin.time.Instant
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessageType

internal data class ChatRecord(
    val id: Long,
    val senderId: Long,
    val recipientId: Long,
    val body: String,
    val createdAt: Instant,
    val type: ChatMessageType,
    val requestHash: String?,
    val attachments: List<ChatAttachmentRecord> = emptyList(),
)

internal data class ChatAttachmentRecord(
    val metadata: ChatAttachment,
    val storageKey: String,
)

internal fun ChatMessageType.wireName(): String = name.lowercase()

internal fun chatMessageType(wireName: String): ChatMessageType? =
    ChatMessageType.entries.firstOrNull { it.wireName() == wireName }
