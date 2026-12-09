package top.krushiler.tracktalk.feature.chat

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import top.krushiler.tracktalk.model.ChatAttachment

class VoiceAudioTest {
    @Test
    fun ffmpegNormalizesBrowserVoiceFormatsWhenInstalled() = runBlocking {
        assumeTrue(canRun("ffprobe", "-version") && canRun("ffmpeg", "-version"))
        val directory = Files.createTempDirectory("tracktalk-voice-test-")
        try {
            val browserOutputs = listOf(
                Triple("clip.webm", "audio/webm", listOf("-c:a", "libopus", "-f", "webm", "-live", "1")),
                Triple("clip.ogg", "audio/ogg", listOf("-c:a", "libopus", "-f", "ogg")),
                Triple("clip.mp4", "audio/mp4", listOf("-c:a", "aac", "-movflags", "+empty_moov+frag_keyframe")),
            )
            val processor = VoiceAudioProcessor()
            for ((filename, type, options) in browserOutputs) {
                val source = directory.resolve(filename)
                assertTrue(canRun(*(
                    listOf("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=1") +
                        options + source.toString()
                    ).toTypedArray()), "Could not generate test input $filename")
                val attachment = StagedChatAttachment(ChatAttachment(0, filename, type, Files.size(source)), source, byteArrayOf())
                val converted = processor.withNormalized(attachment) { audio ->
                    assertEquals("voice.m4a", audio.metadata.filename)
                    assertEquals("audio/mp4", audio.metadata.contentType)
                    assertNotEquals(source, audio.path)
                    assertTrue(Files.size(audio.path) > 0)
                    audio.path
                }
                assertTrue(Files.notExists(converted))
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun canRun(vararg command: String): Boolean = try {
        val process = ProcessBuilder(command.toList())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        try {
            process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    } catch (_: IOException) {
        false
    }
}
