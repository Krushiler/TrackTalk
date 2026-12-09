package top.krushiler.tracktalk.feature.chat

import io.ktor.http.BadContentTypeFormatException
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.hooks.ReceiveRequestBytes
import io.ktor.server.request.contentLength
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveMultipart
import io.ktor.util.AttributeKey
import io.ktor.utils.io.WriterJob
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writer
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import top.krushiler.tracktalk.http.ApiException
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessageType

private const val MAX_ATTACHMENTS = 10
internal const val MAX_ATTACHMENT_BYTES = 50L * 1024 * 1024
private const val MAX_MULTIPART_BYTES = MAX_ATTACHMENT_BYTES + 128L * 1024
private val uploadReader = AttributeKey<WriterJob>("ChatUploadReader")
private val uploadLimitExceeded = AttributeKey<AtomicBoolean>("ChatUploadLimitExceeded")
private val mimeTypePattern = Regex("[a-z0-9][a-z0-9!#$%&'^_.+`|~-]*/[a-z0-9][a-z0-9!#$%&'^_.+`|~-]*")
private val uploadLogger = LoggerFactory.getLogger("ChatUpload")
private val imageTypes = setOf(
    "image/jpeg", "image/jpg", "image/png", "image/gif", "image/webp", "image/heic", "image/heif", "image/avif",
    "image/bmp",
)
private val videoTypes = setOf(
    "video/mp4", "video/quicktime", "video/webm", "video/3gpp", "video/3gpp2", "video/ogg", "video/mpeg",
    "video/x-matroska", "video/x-msvideo", "video/avi",
)

internal val ChatUploadLimit = createRouteScopedPlugin("ChatUploadLimit") {
    on(ReceiveRequestBytes) { call, body ->
        if (!call.request.contentType().match(ContentType.MultiPart.FormData)) {
            body
        } else {
            val exceeded = AtomicBoolean()
            call.attributes.put(uploadLimitExceeded, exceeded)
            val limited = call.writer {
                val count = body.copyTo(channel, MAX_MULTIPART_BYTES)
                if (count == MAX_MULTIPART_BYTES && body.readAvailable(ByteArray(1)) != -1) {
                    // Report overflow without failing the multipart parser's coroutine.
                    exceeded.set(true)
                }
                body.closedCause?.let { throw it }
            }
            call.attributes.put(uploadReader, limited)
            limited.channel
        }
    }
}

internal data class StagedChatAttachment(val metadata: ChatAttachment, val path: Path, val hash: ByteArray)

internal data class ChatUpload(
    val type: ChatMessageType,
    val body: String,
    val clientMessageId: String,
    val files: List<StagedChatAttachment>,
) {
    fun requestHash(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DataOutputStream(DigestOutputStream(OutputStream.nullOutputStream(), digest)).use { output ->
            output.writeUTF(type.wireName())
            output.writeUTF(body)
            files.forEach { file ->
                output.writeUTF(file.metadata.filename)
                output.writeUTF(file.metadata.contentType)
                output.writeLong(file.metadata.size)
                output.write(file.hash)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }
}

internal suspend fun <T> ApplicationCall.withChatUpload(block: suspend (ChatUpload) -> T): T {
    val temporaryFiles = mutableListOf<Path>()
    try {
        return block(receiveChatUpload(temporaryFiles))
    } finally {
        attributes.getOrNull(uploadReader)?.job?.cancel()
        withContext(NonCancellable + Dispatchers.IO) {
            temporaryFiles.forEach { path ->
                try {
                    Files.deleteIfExists(path)
                } catch (error: IOException) {
                    uploadLogger.warn("Could not remove chat upload temporary file", error)
                }
            }
        }
    }
}

private suspend fun ApplicationCall.receiveChatUpload(temporaryFiles: MutableList<Path>): ChatUpload {
    if ((request.contentLength() ?: 0) > MAX_MULTIPART_BYTES) {
        throw attachmentSizeError()
    }
    val fields = mutableMapOf<String, String>()
    val files = mutableListOf<StagedChatAttachment>()
    var remainingBytes = MAX_ATTACHMENT_BYTES

    try {
        receiveMultipart(formFieldLimit = MAX_ATTACHMENT_BYTES).forEachPart { part ->
            try {
                when (part) {
                    is PartData.FormItem -> {
                        val name = part.name
                        if (name == null || name !in setOf("type", "body", "clientMessageId") || name in fields) {
                            throw badUpload("Invalid chat upload field")
                        }
                        val maxLength = when (name) {
                            "type" -> 16
                            "clientMessageId" -> 36
                            else -> 4000
                        }
                        if (part.value.length > maxLength) throw badUpload("$name is too long")
                        fields[name] = part.value
                    }
                    is PartData.FileItem -> {
                        if (part.name != "files") throw badUpload("Invalid chat upload file field")
                        if (files.size == MAX_ATTACHMENTS) throw badUpload("A message can have up to $MAX_ATTACHMENTS attachments")
                        val file = part.stage(files.size, remainingBytes, temporaryFiles)
                        remainingBytes -= file.metadata.size
                        files += file
                    }
                    else -> throw badUpload("Invalid chat upload part")
                }
            } finally {
                part.release()
            }
        }
    } catch (error: IOException) {
        if (attributes.getOrNull(uploadLimitExceeded)?.get() == true ||
            error.message.orEmpty().contains("Multipart content length exceeds limit")
        ) {
            throw attachmentSizeError()
        }
        throw badUpload("Invalid multipart upload")
    } catch (_: BadContentTypeFormatException) {
        throw ApiException(HttpStatusCode.UnsupportedMediaType, "Invalid attachment content type")
    }
    if (attributes.getOrNull(uploadLimitExceeded)?.get() == true) throw attachmentSizeError()

    val type = fields["type"]?.let(::chatMessageType)
        ?.takeUnless { it == ChatMessageType.Text }
        ?: throw badUpload("Invalid attachment message type")
    val body = fields["body"].orEmpty()
    if (files.isEmpty()) throw badUpload("A file is required")
    when (type) {
        ChatMessageType.Audio -> {
            if (body.isNotEmpty()) throw badUpload("Audio messages cannot have text")
            if (files.size != 1) throw badUpload("An audio message requires one recording")
        }
        ChatMessageType.File -> if (files.size != 1) throw badUpload("A file message requires one attachment")
        else -> Unit
    }
    val allowedTypes = when (type) {
        ChatMessageType.Image -> imageTypes
        ChatMessageType.Video -> videoTypes
        else -> null
    }
    if (allowedTypes != null && files.any { it.metadata.contentType !in allowedTypes }) {
        throw ApiException(HttpStatusCode.UnsupportedMediaType, "Invalid ${type.wireName()} attachment content type")
    }
    val id = fields["clientMessageId"] ?: throw badUpload("clientMessageId is required")
    val canonicalId = try {
        UUID.fromString(id).toString().also {
            if (!it.equals(id, ignoreCase = true)) throw badUpload("clientMessageId must be a UUID")
        }
    } catch (_: IllegalArgumentException) {
        throw badUpload("clientMessageId must be a UUID")
    }
    return ChatUpload(type, body.trim(), canonicalId, files)
}

private suspend fun PartData.FileItem.stage(
    position: Int,
    remainingBytes: Long,
    temporaryFiles: MutableList<Path>,
): StagedChatAttachment = withContext(Dispatchers.IO) {
    val mime = contentType?.withoutParameters()?.toString()?.lowercase()
        ?: ContentType.Application.OctetStream.toString()
    if (mime.length > 127 || !mimeTypePattern.matches(mime)) {
        throw ApiException(HttpStatusCode.UnsupportedMediaType, "Invalid attachment content type")
    }
    val filename = originalFileName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        .filterNot(Char::isISOControl).trim().take(255).takeUnless { it.isBlank() || it == "." || it == ".." }
        ?: "attachment"
    val path = Files.createTempFile("tracktalk-upload-", ".tmp")
    temporaryFiles.add(path)
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = Channels.newChannel(DigestOutputStream(Files.newOutputStream(path), digest)).use { channel ->
        provider().copyTo(channel, remainingBytes + 1)
    }
    if (bytes > remainingBytes) throw attachmentSizeError()
    if (bytes == 0L) throw badUpload("Attachments cannot be empty")
    StagedChatAttachment(ChatAttachment(position, filename, mime, bytes), path, digest.digest())
}

private fun attachmentSizeError() = ApiException(HttpStatusCode.PayloadTooLarge, "Attachments exceed 50 MiB per message")

private fun badUpload(message: String) = ApiException(HttpStatusCode.BadRequest, message)
