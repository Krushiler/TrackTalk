package top.krushiler.tracktalk.feature.chat

import io.ktor.http.HttpStatusCode
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import top.krushiler.tracktalk.feature.friendship.FriendshipService
import top.krushiler.tracktalk.feature.push.PushService
import top.krushiler.tracktalk.feature.realtime.RealtimeBusEvent
import top.krushiler.tracktalk.feature.realtime.RealtimeEventBus
import top.krushiler.tracktalk.feature.user.Profiles
import top.krushiler.tracktalk.http.ApiException
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.model.User

internal class ChatService(
    private val messages: ChatRepository,
    private val profiles: Profiles,
    private val friendships: FriendshipService,
    private val events: RealtimeEventBus,
    private val push: PushService,
    private val storage: ChatAttachmentStorage,
    private val voiceAudio: VoiceAudioProcessor,
) {
    private val logger = LoggerFactory.getLogger(ChatService::class.java)

    suspend fun get(currentUserId: Long, messageId: Long): ChatMessage {
        val loaded = load(currentUserId, messageId)
        return loaded.message.toMessage(profiles.user(loaded.sender))
    }

    suspend fun getAttachment(currentUserId: Long, messageId: Long, position: Int): DownloadChatAttachment {
        val message = load(currentUserId, messageId).message
        val attachment = message.attachments.firstOrNull { it.metadata.position == position }
            ?: throw ApiException(HttpStatusCode.NotFound, "Attachment not found")
        return DownloadChatAttachment(message.type, attachment)
    }

    // Called on the I/O dispatcher while producing a download response.
    fun openAttachment(attachment: ChatAttachmentRecord, range: LongRange?): InputStream {
        val input = try {
            storage.open(attachment.storageKey, range)
        } catch (error: Exception) {
            throw storageUnavailable(error)
        }
        return input ?: throw ApiException(HttpStatusCode.NotFound, "Attachment not found")
    }

    suspend fun list(currentUserId: Long, otherUserId: Long, beforeId: Long?, limit: Int): List<ChatMessage> {
        if (otherUserId == currentUserId) {
            throw ApiException(HttpStatusCode.BadRequest, "Cannot list messages with yourself")
        }
        friendships.requireAccepted(currentUserId, otherUserId)
        val page = when (val listed = messages.list(currentUserId, otherUserId, beforeId, limit)) {
            MessagePage.MissingUser -> throw ApiException(HttpStatusCode.Unauthorized, "User not found")
            is MessagePage.Listed -> listed.rows
        }
        return page.map { row -> row.message.toMessage(row.sender?.let { profiles.user(it) }) }
    }

    suspend fun send(currentUserId: Long, otherUserId: Long, body: String): ChatMessage {
        if (otherUserId == currentUserId) {
            throw ApiException(HttpStatusCode.BadRequest, "Cannot message yourself")
        }
        if (body.length > 4000) {
            throw ApiException(HttpStatusCode.BadRequest, "body is too long")
        }
        val text = body.trim()
        if (text.isEmpty()) {
            throw ApiException(HttpStatusCode.BadRequest, "body cannot be empty")
        }
        friendships.requireAccepted(currentUserId, otherUserId)
        val sent = messages.send(currentUserId, otherUserId, text).requireSent()
        deliver(sent)
        return sent.message.toMessage(profiles.user(sent.sender))
    }

    suspend fun requireAttachmentRecipient(currentUserId: Long, otherUserId: Long) {
        friendships.requireAccepted(currentUserId, otherUserId)
    }

    suspend fun sendUpload(currentUserId: Long, otherUserId: Long, upload: ChatUpload): ChatMessage {
        val requestHash = upload.requestHash()
        messages.findSent(currentUserId, upload.clientMessageId)?.let { existing ->
            return existing.requireMatching(otherUserId, requestHash)
        }
        return if (upload.type == ChatMessageType.Audio) {
            voiceAudio.withNormalized(upload.files.single()) { recording ->
                persistUpload(currentUserId, otherUserId, upload, requestHash, listOf(recording))
            }
        } else {
            persistUpload(currentUserId, otherUserId, upload, requestHash, upload.files)
        }
    }

    private suspend fun persistUpload(
        currentUserId: Long,
        otherUserId: Long,
        upload: ChatUpload,
        requestHash: String,
        files: List<StagedChatAttachment>,
    ): ChatMessage {
        val staged = files.map { file -> ChatAttachmentRecord(file.metadata, UUID.randomUUID().toString()) }
        val attemptedKeys = mutableListOf<String>()
        var saved = false
        val sent = try {
            withContext(Dispatchers.IO) {
                try {
                    staged.zip(files).forEach { (record, file) ->
                        attemptedKeys += record.storageKey
                        storage.put(record.storageKey, file.path, file.metadata.size, file.metadata.contentType)
                    }
                } catch (error: Exception) {
                    throw storageUnavailable(error)
                }
            }
            withContext(NonCancellable) {
                // The friendship may have changed while the upload was in progress.
                friendships.requireAccepted(currentUserId, otherUserId)
                messages.send(
                    currentUserId = currentUserId,
                    otherUserId = otherUserId,
                    body = upload.body,
                    type = upload.type,
                    clientMessageId = upload.clientMessageId,
                    requestHash = requestHash,
                    attachments = staged,
                ).requireSent().also { saved = it.created }
            }
        } finally {
            if (!saved) withContext(NonCancellable + Dispatchers.IO) {
                attemptedKeys.forEach { key ->
                    try {
                        storage.delete(key)
                    } catch (error: Exception) {
                        logger.warn("Could not remove a staged chat attachment", error)
                    }
                }
            }
        }
        if (sent.created) {
            withContext(NonCancellable) { deliver(sent) }
        }
        return sent.requireMatching(otherUserId, requestHash)
    }

    private suspend fun load(currentUserId: Long, messageId: Long): LoadedMessage.Found =
        when (val loaded = messages.find(currentUserId, messageId)) {
            LoadedMessage.MissingUser -> throw ApiException(HttpStatusCode.Unauthorized, "User not found")
            LoadedMessage.NotFound -> throw ApiException(HttpStatusCode.NotFound, "Message not found")
            is LoadedMessage.Found -> loaded
        }

    private suspend fun SentMessage.Sent.requireMatching(otherUserId: Long, requestHash: String): ChatMessage {
        if (message.recipientId != otherUserId || message.requestHash != requestHash) {
            throw ApiException(HttpStatusCode.Conflict, "clientMessageId is already in use for a different message")
        }
        return message.toMessage(profiles.user(sender))
    }

    private fun SentMessage.requireSent(): SentMessage.Sent = when (this) {
        SentMessage.MissingUser -> throw ApiException(HttpStatusCode.Unauthorized, "User not found")
        SentMessage.RecipientMissing -> throw ApiException(HttpStatusCode.NotFound, "User not found")
        is SentMessage.Sent -> this
    }

    private suspend fun deliver(sent: SentMessage.Sent) {
        val message = sent.message
        events.publish(
            RealtimeBusEvent.ChatMessageReceived(
                recipientId = message.recipientId,
                messageId = message.id,
                userId = message.senderId,
                createdAt = message.createdAt,
            ),
        )
        val preview = message.body.ifEmpty {
            when (message.type) {
                ChatMessageType.Text -> ""
                ChatMessageType.Image -> if (message.attachments.size == 1) "Photo" else "Photos"
                ChatMessageType.Video -> if (message.attachments.size == 1) "Video" else "Videos"
                ChatMessageType.File -> "File"
                ChatMessageType.Audio -> "Voice message"
            }
        }.let { text -> if (text.length <= 100) text else text.take(97) + "..." }
        push.send(
            userId = message.recipientId,
            title = sent.sender.username,
            body = preview,
            data = mapOf(
                "type" to "chat_message",
                "message_id" to message.id.toString(),
                "user_id" to message.senderId.toString(),
            ),
            skipIfOnline = true,
        )
    }

    private fun storageUnavailable(error: Exception): ApiException {
        if (error is CancellationException) throw error
        logger.error("Chat attachment storage operation failed", error)
        return ApiException(HttpStatusCode.ServiceUnavailable, "Attachment storage is unavailable")
    }

    private fun ChatRecord.toMessage(sender: User?): ChatMessage = ChatMessage(
        id = id,
        senderId = senderId,
        recipientId = recipientId,
        body = body,
        createdAt = createdAt,
        sender = sender,
        type = type,
        attachments = attachments.map { it.metadata },
    )
}

internal data class DownloadChatAttachment(val type: ChatMessageType, val file: ChatAttachmentRecord)
