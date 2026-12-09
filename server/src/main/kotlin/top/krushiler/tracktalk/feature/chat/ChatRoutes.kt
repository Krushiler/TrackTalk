package top.krushiler.tracktalk.feature.chat

import io.ktor.http.BadContentTypeFormatException
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.RangeUnits
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentRangeHeaderValue
import io.ktor.http.parseRangesSpecifier
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.krushiler.tracktalk.dto.ChatMessageCreate
import top.krushiler.tracktalk.http.ApiException
import top.krushiler.tracktalk.http.limitQuery
import top.krushiler.tracktalk.http.longParam
import top.krushiler.tracktalk.http.optionalLongQuery
import top.krushiler.tracktalk.http.userId
import top.krushiler.tracktalk.model.ChatMessageType

internal fun Route.chatRoutes(chat: ChatService) {
    get("/messages/{messageId}") {
        call.respond(chat.get(call.userId(), call.longParam("messageId")))
    }
    get("/messages/{messageId}/attachments/{position}") {
        val messageId = call.longParam("messageId")
        val position = call.parameters["position"]?.toIntOrNull()
        if (messageId !in 1..Int.MAX_VALUE.toLong() || position == null || position < 0) {
            throw ApiException(HttpStatusCode.NotFound, "Attachment not found")
        }
        call.respondAttachment(chat, chat.getAttachment(call.userId(), messageId, position))
    }
}

internal fun Route.chatByUserRoutes(chat: ChatService) {
    get("/{userId}/messages") {
        call.respond(
            chat.list(
                currentUserId = call.userId(),
                otherUserId = call.longParam("userId"),
                beforeId = call.optionalLongQuery("before_id"),
                limit = call.limitQuery(),
            ),
        )
    }
    post("/{userId}/messages") {
        val userId = call.userId()
        val recipientId = call.longParam("userId")
        val contentType = try {
            call.request.contentType()
        } catch (_: BadContentTypeFormatException) {
            throw ApiException(HttpStatusCode.UnsupportedMediaType, "Invalid request content type")
        }
        val message = if (contentType.match(ContentType.MultiPart.FormData)) {
            chat.requireAttachmentRecipient(userId, recipientId)
            call.withChatUpload { upload -> chat.sendUpload(userId, recipientId, upload) }
        } else {
            chat.send(userId, recipientId, call.receive<ChatMessageCreate>().body)
        }
        call.respond(HttpStatusCode.Created, message)
    }.install(ChatUploadLimit)
}

private suspend fun ApplicationCall.respondAttachment(chat: ChatService, download: DownloadChatAttachment) {
    val metadata = download.file.metadata
    val requestedRanges = request.headers[HttpHeaders.Range]
        ?.takeIf { request.headers[HttpHeaders.IfRange] == null }
        ?.let(::parseRangesSpecifier)
        ?.takeIf { it.ranges.size == 1 }
    val range = requestedRanges?.mergeToSingle(metadata.size)
    if (requestedRanges != null && range == null) {
        response.header(HttpHeaders.ContentRange, contentRangeHeaderValue(null, metadata.size, RangeUnits.Bytes))
        throw ApiException(HttpStatusCode.RequestedRangeNotSatisfiable, "Requested bytes are outside the attachment")
    }
    val genericFile = download.type == ChatMessageType.File
    val mediaType = if (genericFile) ContentType.Application.OctetStream else ContentType.parse(metadata.contentType)
    val downloadHeaders = Headers.build {
        append(HttpHeaders.AcceptRanges, "bytes")
        append(HttpHeaders.CacheControl, "private, no-store")
        append("X-Content-Type-Options", "nosniff")
        if (range != null) append(HttpHeaders.ContentRange, contentRangeHeaderValue(range, metadata.size, RangeUnits.Bytes))
        if (genericFile) {
            val filename = metadata.filename.replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            append(
                HttpHeaders.ContentDisposition,
                ContentDisposition.Attachment
                    .withParameter(ContentDisposition.Parameters.FileName, filename)
                    .withParameter(ContentDisposition.Parameters.FileNameAsterisk, metadata.filename)
                    .toString(),
            )
        }
    }
    val length = range?.let { it.last - it.first + 1 } ?: metadata.size
    val responseStatus = if (range == null) HttpStatusCode.OK else HttpStatusCode.PartialContent
    withContext(Dispatchers.IO) {
        respond(object : OutgoingContent.ReadChannelContent() {
            override val headers = downloadHeaders
            override val status = responseStatus
            override val contentType = mediaType
            override val contentLength = length

            override fun readFrom(): ByteReadChannel = chat.openAttachment(download.file, range).toByteReadChannel()
        })
    }
}
