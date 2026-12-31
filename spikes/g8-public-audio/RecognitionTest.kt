package io.github.ictimon.tinyasr.audio

import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

/** Explicit finite public fixture only. Copied into a scratch audio test graph
 * that depends on the actual staged core JAR, not producer or friend sources.
 * The fake permission/producer is internal; no hardware or system query. */
class PublicRecognitionTest {
    @Test fun scopedCaptureFeedsActualRecognizerAndSharesSingleClaim() = runBlocking {
        val root = Path.of(checkNotNull(System.getenv("TINYASR_PUBLIC_FIXTURES")))
        val models = root.resolve("models-粵語🙂")
        val config = TinyAsrConfig(listOf(
            ModelAsset("asr", models.resolve("en-es-it-pt.tzf").toString()),
            ModelAsset("vad", models.resolve("silero_vad.onnx").toString()),
            ModelAsset("paragraph", models.resolve("tinypar.tpar").toString()),
            ModelAsset("lid", models.resolve("tinylid.bin").toString()),
        ))
        val raw = ByteBuffer.wrap(Files.readAllBytes(root.resolve("pcm/en.f32le")))
            .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val pcm = FloatArray(raw.remaining()).also { raw.get(it) }
        val ring = NativeAudioRing(NativeAudioFormat(16000, 1), pcm.size + 1)
        val scope = this
        val backend = MemoryCaptureBackend(ring, scope, chunkFrames = 137, readFrames = 480)
        withTinyAsr(config) { asr ->
            val baseline = asr.recognize(PcmSource.fromSamples(pcm), Language.auto()).last()
            assertEquals(Completion.SPEECH, baseline.completion)
            MicrophoneHost(backend).withMicrophone { mic ->
                var offset = 0
                while (offset < pcm.size) {
                    val n = minOf(701, pcm.size - offset)
                    assertEquals(OfferResult.Accepted, ring.offer(offset.toLong(), pcm, offset, n))
                    offset += n
                }
                mic.stop()
                var duplicates = 0
                var final: RecognitionUpdate? = null
                asr.recognize(mic, Language.auto()).collect { update ->
                    if (duplicates == 0) {
                        // Both paths claim the SAME SDK factory instance.
                        assertEquals(CaptureFault.AlreadyConsumed,
                            assertFailsWith<CaptureException> { mic.chunks.collect {} }.fault)
                        assertFailsWith<AsrException.InputConsumed> { asr.recognize(mic, Language.English).collect {} }
                        duplicates++
                    }
                    final = update
                }
                assertEquals(1, duplicates)
                val completed = checkNotNull(final)
                assertEquals(baseline.confirmed, completed.confirmed)
                assertEquals(baseline.language, completed.language)
                assertEquals(Completion.SPEECH, completed.completion)
                assertEquals(CaptureOutcome.Delivered(pcm.size.toLong()), mic.state.value.outcome)
                assertEquals(CaptureRelease.Released, mic.state.value.release)
            }
            // Real core remains usable after capture settles.
            assertEquals(baseline.confirmed, asr.recognize(PcmSource.fromSamples(pcm), Language.auto()).last().confirmed)
        }
    }
}
