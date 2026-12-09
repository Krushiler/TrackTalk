package top.krushiler.tracktalk.feature.chat

import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import org.slf4j.LoggerFactory
import top.krushiler.tracktalk.GmsJson
import top.krushiler.tracktalk.http.ApiException

private const val VOICE_CONTENT_TYPE = "audio/mp4"
private const val MAX_VOICE_SECONDS = 300
private const val AAC_FRAME_TOLERANCE_SECONDS = 0.064
private const val MAX_CONVERTED_BYTES = 5L * 1024 * 1024
private const val MAX_PROBE_OUTPUT_BYTES = 16 * 1024
private const val MP4_FTYP = 0x66747970
private const val MP4_MOOF = 0x6d6f6f66
private val voiceLogger = LoggerFactory.getLogger("VoiceAudio")

internal class VoiceAudioProcessor(
    private val runTool: suspend (command: List<String>, output: Path?) -> Boolean = ::runVoiceTool,
) {
    private val slots = Semaphore(2)

    suspend fun <T> withNormalized(
        input: StagedChatAttachment,
        block: suspend (StagedChatAttachment) -> T,
    ): T {
        val source = when (input.metadata.contentType) {
            VOICE_CONTENT_TYPE, "audio/x-m4a" -> VoiceSource.Mp4
            "audio/webm" -> VoiceSource.WebM
            "audio/ogg" -> VoiceSource.Ogg
            else -> throw ApiException(HttpStatusCode.UnsupportedMediaType, "Voice messages require AAC or Opus audio")
        }
        var convertedFile: Path? = null
        try {
            val recording = slots.withPermit {
                withContext(Dispatchers.IO) {
                    val duration = probe(input.path, source)
                    val path = if (source == VoiceSource.Mp4 && duration != null && isFlatMp4(input.path)) {
                        input.path
                    } else {
                        Files.createTempFile("tracktalk-voice-", ".m4a").also { output ->
                            convertedFile = output
                            normalize(input.path, source, output)
                        }
                    }
                    input.copy(
                        path = path,
                        metadata = input.metadata.copy(
                            filename = "voice.m4a",
                            contentType = VOICE_CONTENT_TYPE,
                            size = Files.size(path),
                        ),
                    )
                }
            }
            return block(recording)
        } finally {
            convertedFile?.let { output ->
                withContext(NonCancellable + Dispatchers.IO) { deleteVoiceTemporaryFile(output) }
            }
        }
    }

    private suspend fun probe(path: Path, source: VoiceSource): Double? {
        val output = Files.createTempFile("tracktalk-voice-probe-", ".json")
        val response = try {
            val command = listOf("ffprobe", "-v", "error", "-max_alloc", "67108864") + source.inputOptions + listOf(
                "-show_entries", "stream=codec_name,codec_type,duration:format=duration", "-of", "json", "-i", path.toString(),
            )
            if (!runTool(command, output)) throw invalidVoiceAudio()
            val bytes = Files.newInputStream(output).use { it.readNBytes(MAX_PROBE_OUTPUT_BYTES + 1) }
            if (bytes.size > MAX_PROBE_OUTPUT_BYTES) throw invalidVoiceAudio()
            GmsJson.decodeFromString<VoiceProbe>(bytes.decodeToString())
        } catch (_: SerializationException) {
            throw invalidVoiceAudio()
        } finally {
            deleteVoiceTemporaryFile(output)
        }
        val stream = response.streams.singleOrNull()
        if (stream?.codecType != "audio" || stream.codecName != source.codec) throw invalidVoiceAudio()
        val duration = listOfNotNull(stream.duration, response.format?.duration)
            .mapNotNull { it.toDoubleOrNull()?.takeIf { seconds -> seconds.isFinite() && seconds > 0 } }
            .maxOrNull()
        if (duration != null && duration > MAX_VOICE_SECONDS + AAC_FRAME_TOLERANCE_SECONDS) throw voiceTooLong()
        return duration
    }

    private suspend fun normalize(input: Path, source: VoiceSource, output: Path) {
        val maxOutputBytes = if (source == VoiceSource.Mp4) MAX_ATTACHMENT_BYTES else MAX_CONVERTED_BYTES
        val codec = if (source == VoiceSource.Mp4) listOf("-c:a", "copy") else listOf(
            "-c:a", "aac", "-profile:a", "aac_low", "-ac", "1", "-ar", "24000", "-b:a", "48000",
        )
        val command = listOf(
            "ffmpeg", "-nostdin", "-v", "error", "-xerror", "-max_alloc", "67108864", "-filter_threads", "1",
        ) + source.inputOptions + listOf(
            "-threads", "1", "-i", input.toString(), "-map", "0:a:0", "-map_metadata", "-1", "-map_chapters", "-1",
            // Write one extra second to distinguish long input from a completed five-minute recording.
            "-t", (MAX_VOICE_SECONDS + 1).toString(),
        ) + codec + listOf(
            "-threads", "1", "-movflags", "+faststart", "-f", "ipod",
            "-fs", maxOutputBytes.toString(), "-y", output.toString(),
        )
        if (!runTool(command, null)) throw invalidVoiceAudio()
        if (Files.size(output) >= maxOutputBytes) {
            throw ApiException(HttpStatusCode.PayloadTooLarge, "Converted voice recording exceeds the upload size limit")
        }
        if (probe(output, VoiceSource.Mp4) == null) throw invalidVoiceAudio()
    }
}

private enum class VoiceSource(demuxer: String, val codec: String) {
    Mp4("mov", "aac"),
    WebM("matroska", "opus"),
    Ogg("ogg", "opus");

    val inputOptions = listOf("-protocol_whitelist", "file", "-max_streams", "2", "-f", demuxer) +
        if (demuxer == "mov") listOf("-enable_drefs", "0") else emptyList()
}

@Serializable
private data class VoiceProbe(val streams: List<VoiceStream> = emptyList(), val format: VoiceFormat? = null)

@Serializable
private data class VoiceStream(val codecName: String? = null, val codecType: String? = null, val duration: String? = null)

@Serializable
private data class VoiceFormat(val duration: String? = null)

private fun isFlatMp4(path: Path): Boolean = RandomAccessFile(path.toFile(), "r").use { input ->
    val length = input.length()
    var fileType = false
    var start = 0L
    var boxes = 0
    while (length - start >= 8) {
        if (++boxes > 256) return@use false
        input.seek(start)
        val size32 = Integer.toUnsignedLong(input.readInt())
        val type = input.readInt()
        val size = when (size32) {
            0L -> length - start
            1L -> if (length - start >= 16) input.readLong() else return@use false
            else -> size32
        }
        if (size < input.filePointer - start || size > length - start) return@use false
        if (type == MP4_MOOF) return@use false
        if (type == MP4_FTYP) fileType = true
        start += size
    }
    fileType && start == length
}

private suspend fun runVoiceTool(command: List<String>, output: Path?): Boolean = runInterruptible(Dispatchers.IO) {
    val process = try {
        ProcessBuilder(command)
            .redirectOutput(output?.let { ProcessBuilder.Redirect.to(it.toFile()) } ?: ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    } catch (error: IOException) {
        voiceLogger.error("Unable to start ${command.first()} for a voice message", error)
        throw ApiException(HttpStatusCode.ServiceUnavailable, "Voice processing is unavailable")
    }
    try {
        process.outputStream.close()
        if (!process.waitFor(30, TimeUnit.SECONDS)) throw invalidVoiceAudio()
        process.exitValue() == 0
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}

private fun deleteVoiceTemporaryFile(path: Path) {
    try {
        Files.deleteIfExists(path)
    } catch (error: IOException) {
        voiceLogger.warn("Could not remove a voice processing temporary file", error)
    }
}

private fun invalidVoiceAudio() = ApiException(HttpStatusCode.BadRequest, "Invalid voice recording")

private fun voiceTooLong() = ApiException(HttpStatusCode.PayloadTooLarge, "Voice messages can be up to 5 minutes")
