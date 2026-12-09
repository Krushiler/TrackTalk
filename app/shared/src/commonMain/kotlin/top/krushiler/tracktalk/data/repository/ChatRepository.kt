package top.krushiler.tracktalk.data.repository

import kotlin.uuid.Uuid
import top.krushiler.tracktalk.data.network.HttpRoutes
import top.krushiler.tracktalk.dto.ChatMessageCreate
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.platform.ChatLocalFile

class ChatRepository(
    private val http: HttpRoutes,
) {
    suspend fun messages(userId: Long, beforeId: Long? = null, limit: Int = 50): List<ChatMessage> =
        http.messages(userId, beforeId, limit)

    suspend fun send(userId: Long, body: String): ChatMessage =
        http.sendMessage(userId, ChatMessageCreate(body))

    suspend fun message(messageId: Long): ChatMessage = http.message(messageId)

    internal suspend fun sendAttachments(
        userId: Long,
        type: ChatMessageType,
        body: String,
        files: List<ChatLocalFile>,
        clientMessageId: Uuid,
    ): ChatMessage = http.sendAttachments(userId, type, body, files, clientMessageId)

    internal suspend fun attachment(messageId: Long, attachment: ChatAttachment): ByteArray =
        http.attachment(messageId, attachment)
}
