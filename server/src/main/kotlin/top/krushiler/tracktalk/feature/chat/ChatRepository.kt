package top.krushiler.tracktalk.feature.chat

import kotlin.time.Clock
import kotlin.time.Instant
import java.sql.SQLException
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import top.krushiler.tracktalk.database.ChatMessageAttachments
import top.krushiler.tracktalk.database.ChatMessages
import top.krushiler.tracktalk.database.GmsDatabase
import top.krushiler.tracktalk.database.asDbId
import top.krushiler.tracktalk.database.toKotlinInstant
import top.krushiler.tracktalk.database.toOffsetDateTime
import top.krushiler.tracktalk.feature.user.UserRecord
import top.krushiler.tracktalk.feature.user.findUser
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessageType

internal class ChatRepository(private val database: GmsDatabase) {
    suspend fun find(currentUserId: Long, messageId: Long): LoadedMessage = database.transaction {
        if (findUser(currentUserId) == null) return@transaction LoadedMessage.MissingUser
        val row = findChatMessage(messageId)
        if (row == null || currentUserId !in setOf(row.senderId, row.recipientId)) {
            return@transaction LoadedMessage.NotFound
        }
        val sender = findUser(row.senderId) ?: return@transaction LoadedMessage.NotFound
        LoadedMessage.Found(row.withAttachments(), sender)
    }

    suspend fun list(currentUserId: Long, otherUserId: Long, beforeId: Long?, limit: Int): MessagePage =
        database.transaction {
            if (findUser(currentUserId) == null) return@transaction MessagePage.MissingUser
            val rows = listChatMessages(
                firstUserId = currentUserId,
                secondUserId = otherUserId,
                beforeId = beforeId,
                limit = limit.coerceIn(1, 100),
            )
            val attachments = findAttachments(rows.filter { it.type != ChatMessageType.Text }.map { it.id })
            MessagePage.Listed(rows.map { row ->
                MessageRow(row.copy(attachments = attachments[row.id].orEmpty()), findUser(row.senderId))
            })
        }

    suspend fun findSent(currentUserId: Long, clientMessageId: String): SentMessage.Sent? = database.transaction {
        val me = findUser(currentUserId) ?: return@transaction null
        findSentChatMessage(currentUserId, clientMessageId)?.let { row ->
            SentMessage.Sent(row.withAttachments(), me, created = false)
        }
    }

    suspend fun send(
        currentUserId: Long,
        otherUserId: Long,
        body: String,
        type: ChatMessageType = ChatMessageType.Text,
        clientMessageId: String? = null,
        requestHash: String? = null,
        attachments: List<ChatAttachmentRecord> = emptyList(),
    ): SentMessage = try {
        database.transaction {
            val me = findUser(currentUserId) ?: return@transaction SentMessage.MissingUser
            if (findUser(otherUserId) == null) return@transaction SentMessage.RecipientMissing
            val row = insertChatMessage(
                senderId = me.id,
                recipientId = otherUserId,
                body = body,
                createdAt = Clock.System.now(),
                type = type,
                clientMessageId = clientMessageId,
                requestHash = requestHash,
                attachments = attachments,
            )
            SentMessage.Sent(row, me, created = true)
        }
    } catch (error: SQLException) {
        if (clientMessageId == null || error.sqlState != "23505") throw error
        // A concurrent request can win the unique-key insert while this request uploads.
        findSent(currentUserId, clientMessageId) ?: throw error
    }
}

private fun findChatMessage(id: Long): ChatRecord? =
    ChatMessages.selectAll()
        .where { ChatMessages.id eq id.asDbId() }
        .singleOrNull()
        ?.toChat()

private fun findSentChatMessage(senderId: Long, clientMessageId: String): ChatRecord? =
    ChatMessages.selectAll()
        .where { (ChatMessages.senderId eq senderId.asDbId()) and (ChatMessages.clientMessageId eq clientMessageId) }
        .singleOrNull()
        ?.toChat()

private fun ChatRecord.withAttachments(): ChatRecord =
    if (type == ChatMessageType.Text) this else copy(attachments = findAttachments(listOf(id))[id].orEmpty())

private fun findAttachments(messageIds: List<Long>): Map<Long, List<ChatAttachmentRecord>> {
    if (messageIds.isEmpty()) return emptyMap()
    return ChatMessageAttachments.selectAll()
        .where { ChatMessageAttachments.messageId inList messageIds.map { it.asDbId() } }
        .orderBy(ChatMessageAttachments.position to SortOrder.ASC)
        .groupBy({ it[ChatMessageAttachments.messageId].toLong() }, { it.toChatAttachment() })
}

private fun listChatMessages(
    firstUserId: Long,
    secondUserId: Long,
    beforeId: Long?,
    limit: Int,
): List<ChatRecord> {
    val first = firstUserId.asDbId()
    val second = secondUserId.asDbId()
    val conversation = (
        (ChatMessages.senderId eq first) and (ChatMessages.recipientId eq second)
        ) or (
        (ChatMessages.senderId eq second) and (ChatMessages.recipientId eq first)
        )
    return ChatMessages.selectAll()
        .where {
            if (beforeId == null) {
                conversation
            } else {
                conversation and (ChatMessages.id less beforeId.asDbId())
            }
        }
        .orderBy(ChatMessages.id to SortOrder.DESC)
        .limit(limit)
        .map { it.toChat() }
}

private fun insertChatMessage(
    senderId: Long,
    recipientId: Long,
    body: String,
    createdAt: Instant,
    type: ChatMessageType,
    clientMessageId: String?,
    requestHash: String?,
    attachments: List<ChatAttachmentRecord>,
): ChatRecord {
    val id = ChatMessages.insert {
        it[ChatMessages.senderId] = senderId.asDbId()
        it[ChatMessages.recipientId] = recipientId.asDbId()
        it[ChatMessages.body] = body
        it[ChatMessages.type] = type.wireName()
        it[ChatMessages.clientMessageId] = clientMessageId
        it[ChatMessages.requestHash] = requestHash
        it[ChatMessages.createdAt] = createdAt.toOffsetDateTime()
    } get ChatMessages.id
    attachments.forEach { attachment ->
        ChatMessageAttachments.insert {
            it[messageId] = id
            it[position] = attachment.metadata.position
            it[filename] = attachment.metadata.filename
            it[contentType] = attachment.metadata.contentType
            it[size] = attachment.metadata.size
            it[storageKey] = attachment.storageKey
        }
    }
    return ChatRecord(
        id = id.toLong(),
        senderId = senderId,
        recipientId = recipientId,
        body = body,
        createdAt = createdAt,
        type = type,
        requestHash = requestHash,
        attachments = attachments,
    )
}

private fun ResultRow.toChat(): ChatRecord = ChatRecord(
    id = this[ChatMessages.id].toLong(),
    senderId = this[ChatMessages.senderId].toLong(),
    recipientId = this[ChatMessages.recipientId].toLong(),
    body = this[ChatMessages.body],
    createdAt = this[ChatMessages.createdAt].toKotlinInstant(),
    type = checkNotNull(chatMessageType(this[ChatMessages.type])),
    requestHash = this[ChatMessages.requestHash],
)

private fun ResultRow.toChatAttachment(): ChatAttachmentRecord = ChatAttachmentRecord(
    metadata = ChatAttachment(
        position = this[ChatMessageAttachments.position],
        filename = this[ChatMessageAttachments.filename],
        contentType = this[ChatMessageAttachments.contentType],
        size = this[ChatMessageAttachments.size],
    ),
    storageKey = this[ChatMessageAttachments.storageKey],
)

internal data class MessageRow(val message: ChatRecord, val sender: UserRecord?)

internal sealed interface LoadedMessage {
    data class Found(val message: ChatRecord, val sender: UserRecord) : LoadedMessage
    data object MissingUser : LoadedMessage
    data object NotFound : LoadedMessage
}

internal sealed interface MessagePage {
    data class Listed(val rows: List<MessageRow>) : MessagePage
    data object MissingUser : MessagePage
}

internal sealed interface SentMessage {
    data class Sent(val message: ChatRecord, val sender: UserRecord, val created: Boolean) : SentMessage
    data object MissingUser : SentMessage
    data object RecipientMissing : SentMessage
}
