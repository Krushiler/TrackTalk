@file:UseSerializers(IsoInstantSerializer::class)

package top.krushiler.tracktalk.model

import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import top.krushiler.tracktalk.IsoInstantSerializer

@Serializable
data class ChatMessage(
    val id: Long,
    val senderId: Long,
    val recipientId: Long,
    val body: String,
    val createdAt: Instant,
    val sender: User? = null,
    val type: ChatMessageType = ChatMessageType.Text,
    val attachments: List<ChatAttachment> = emptyList(),
)

@Serializable
enum class ChatMessageType {
    @SerialName("text") Text,
    @SerialName("image") Image,
    @SerialName("video") Video,
    @SerialName("file") File,
    @SerialName("audio") Audio,
}

@Serializable
data class ChatAttachment(
    val position: Int,
    val filename: String,
    val contentType: String,
    val size: Long,
)
