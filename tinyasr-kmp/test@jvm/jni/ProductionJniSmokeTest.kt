package io.github.ictimon.tinyasr.internal.jni

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.*
import io.github.ictimon.tinyasr.internal.lifecycle.SessionOwner
import io.github.ictimon.tinyasr.internal.pcm.PcmInput
import io.github.ictimon.tinyasr.internal.pcm.ingestPcm
import io.github.ictimon.tinyasr.internal.transport.*

/** Run in a separate JVM from JniBridgeTest so the production library
 * must satisfy JNI method resolution without any test-hook symbols.
 */
class ProductionJniSmokeTest {
    @Test fun productionLinkLoadsAndTranscribes() = runTest {
        val library = System.getProperty("tinyasr.jni.production.library")
        assumeTrue(!library.isNullOrBlank(), "explicit production-link scratch library required")
        check(System.getProperty("tinyasr.jni.test.library") == null) { "production smoke requires separate JVM" }
        System.load(checkNotNull(library))
        val root = File(checkNotNull(System.getProperty("tinyasr.jni.test.fixtureRoot")))
        val modelDir = File(root,"models-粵語🙂")
        val data = File(root,"pcm/en.f32le").readBytes()
        val pcm = FloatArray(data.size/4).also { ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
        val transport = JniTransport.open(File(modelDir,"en-es-it-pt.tzf").absolutePath, File(modelDir,"silero_vad.onnx").absolutePath)
        val owner = SessionOwner(transport) { transport.close() }
        try {
            val info = transport.info()
            assertEquals(10,info.abiVersion)
            var units = 0
            val result = ingestPcm(owner,TransportRequest(TransportMode.FILE,"en"),info,PcmInput.fromSamples(pcm)) {
                units += assertIs<TransportRead.FileUnits>(it).units.size
            }
            assertEquals(pcm.size.toLong(),result.totalFrames)
            assertEquals(17,units)
        } finally { owner.close() }
    }
}
