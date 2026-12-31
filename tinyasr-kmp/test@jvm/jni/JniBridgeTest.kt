package io.github.ictimon.tinyasr.internal.jni

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.*
import kotlin.math.abs
import io.github.ictimon.tinyasr.internal.events.*
import io.github.ictimon.tinyasr.internal.lifecycle.*
import io.github.ictimon.tinyasr.internal.pcm.*
import io.github.ictimon.tinyasr.internal.transport.*

/** Test-only exports present solely in the isolated host test library. */
internal object JniTestBindings {
    external fun ownedFixture(variant: Int): ByteArray?
    external fun handleCount(): Int
    external fun holdHandle(handle: Long, kind: Int, entered: CountDownLatch, proceed: CountDownLatch)
}

class JniBridgeTest {
    private fun native() {
        val library = System.getProperty("tinyasr.jni.test.library")
        assumeTrue(!library.isNullOrBlank(), "explicit scratch-linked JNI test library required")
        System.load(checkNotNull(library))
    }
    private fun fixture(): File {
        native()
        val root = System.getProperty("tinyasr.jni.test.fixtureRoot")
        assumeTrue(!root.isNullOrBlank(), "explicit verified local fixture/model scratch required")
        return File(checkNotNull(root))
    }
    private fun models(root: File) = File(root, "models-粵語🙂")
    private fun path(root: File, name: String) = utf8Input(File(models(root), name).absolutePath, TransportOperation.CREATE)
    private fun openModel(root: File) = JniBindings.openModel(path(root,"en-es-it-pt.tzf"), path(root,"silero_vad.onnx"), null)
    private fun code(s: String) = utf8Input(s, TransportOperation.CREATE)
    private fun pcm(root: File, id: String): FloatArray {
        val data = File(root,"pcm/$id.f32le").readBytes()
        assertEquals(0, data.size % 4)
        return FloatArray(data.size/4).also { ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
    }
    private fun release(handle: Long, kind: Int) { if (handle != 0L) JniBindings.closeHandle(handle, kind) }

    @Test fun pureStandardUtf8IsStrict() {
        val text = "粵語🙂 e\u0301"
        assertEquals(text, utf8Output(utf8Input(text, TransportOperation.CREATE), TransportOperation.NEXT))
        assertContentEquals(byteArrayOf(0xF0.toByte(),0x9F.toByte(),0x99.toByte(),0x82.toByte()), utf8Input("🙂", TransportOperation.CREATE))
        assertEquals(TransportFailureKind.INVALID_REQUEST, assertFailsWith<TransportFailure> { utf8Input("a\u0000b", TransportOperation.CREATE) }.kind)
        assertEquals(TransportFailureKind.INVALID_REQUEST, assertFailsWith<TransportFailure> { utf8Input("\uD800", TransportOperation.CREATE) }.kind)
        assertEquals(TransportFailureKind.PROTOCOL, assertFailsWith<TransportFailure> { utf8Output(byteArrayOf(0xC0.toByte(),0x80.toByte()), TransportOperation.NEXT) }.kind)
    }

    @Test fun actualNativeAbiOwnedUtf8NullAndInvalidTokens() {
        native()
        assertEquals(10, JniBindings.version())
        val initial = JniTestBindings.handleCount()
        assertNull(JniTestBindings.ownedFixture(0))
        assertEquals("[]", utf8Output(JniTestBindings.ownedFixture(1)!!,TransportOperation.NEXT))
        val owned = JniTestBindings.ownedFixture(2)!!
        assertEquals("粤語🙂", NativeEventParser().parseFileUnits(utf8Output(owned,TransportOperation.NEXT)).single().text)
        JniTestBindings.ownedFixture(1)
        assertFailsWith<NativeProtocolException> { JniTestBindings.ownedFixture(3) }
        assertFailsWith<NativeLimitException> { JniTestBindings.ownedFixture(4) }
        assertEquals("粤語🙂", NativeEventParser().parseFileUnits(utf8Output(owned,TransportOperation.NEXT)).single().text)
        for (invalid in listOf(0L,-1L,Long.MAX_VALUE,0x123456789L)) {
            assertFailsWith<IllegalArgumentException> { JniBindings.modelLangCount(invalid) }
            assertFailsWith<IllegalArgumentException> { JniBindings.fileNext(invalid) }
            assertFailsWith<IllegalArgumentException> { JniBindings.closeHandle(invalid,JniBindings.MODEL) }
            assertFailsWith<IllegalArgumentException> { JniBindings.push(invalid,JniBindings.LIVE,floatArrayOf(0f),0,1) }
        }
        assertFailsWith<IllegalArgumentException> { JniBindings.openModel(byteArrayOf(0xC0.toByte(),0x80.toByte()),code("x"),null) }
        assertFailsWith<IllegalArgumentException> { JniBindings.openModel(byteArrayOf(65,0,66),code("x"),null) }
        assertFailsWith<IOException> { JniBindings.openLid(byteArrayOf(1,2,3),byteArrayOf(4)) }
        assertEquals(initial,JniTestBindings.handleCount())
    }

    @Test fun rawHandleOwnershipAndPcmValidationAndStaleToken() {
        val root = fixture(); val initial = JniTestBindings.handleCount()
        val model = openModel(root); var child = 0L
        try {
            assertTrue(model > 0)
            val langs = List(JniBindings.modelLangCount(model)) { utf8Output(JniBindings.modelLang(model,it), TransportOperation.INFO) }
            assertContains(langs,"en")
            assertEquals(320,JniBindings.modelChunkMs(model))
            assertFailsWith<IllegalArgumentException> { JniBindings.modelLang(model,-1) }
            assertFailsWith<IllegalArgumentException> { JniBindings.modelLang(model,langs.size) }
            assertFailsWith<IllegalArgumentException> { JniBindings.createSession(model,JniBindings.FILE,code("en,es"),0) }
            assertFailsWith<IllegalArgumentException> { JniBindings.createSession(model,JniBindings.FILE,code("not-a-model-code"),0) }
            assertFailsWith<IllegalArgumentException> { JniBindings.createSession(model,JniBindings.FILE,code("en"),Int.MAX_VALUE) }
            child = JniBindings.createSession(model,JniBindings.FILE,code("en"),0)
            assertFailsWith<IllegalArgumentException> { JniBindings.modelLangCount(child) }
            assertFailsWith<IllegalArgumentException> { JniBindings.createSession(child,JniBindings.FILE,code("en"),0) }
            assertFailsWith<IllegalArgumentException> { JniBindings.closeHandle(child,JniBindings.LIVE) }
            assertFailsWith<IllegalStateException> { JniBindings.closeHandle(model,JniBindings.MODEL) }
            assertFailsWith<IllegalArgumentException> { JniBindings.push(child,JniBindings.FILE,floatArrayOf(0f),Int.MAX_VALUE,1) }
            assertFailsWith<IllegalArgumentException> { JniBindings.push(child,JniBindings.FILE,floatArrayOf(0f),Int.MIN_VALUE,1) }
            assertFailsWith<IllegalArgumentException> { JniBindings.push(child,JniBindings.FILE,floatArrayOf(0f),0,0) }
            assertFailsWith<IllegalArgumentException> { JniBindings.push(child,JniBindings.FILE,FloatArray(16001),0,16001) }
            for (bad in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,1.1f,-1.1f)) {
                assertFailsWith<IllegalArgumentException> { JniBindings.push(child,JniBindings.FILE,floatArrayOf(0f,bad),0,2) }
            }
            // Invalid chunk never partially submitted; valid slice remains usable.
            assertNull(JniBindings.push(child,JniBindings.FILE,floatArrayOf(Float.NaN,0f,Float.NaN),1,1))
            assertFailsWith<IllegalStateException> { JniBindings.finish(child,JniBindings.FILE) }
            assertNull(JniBindings.fileNext(child))
            assertNull(JniBindings.finish(child,JniBindings.FILE))
            assertNull(JniBindings.fileNext(child))
            assertNull(JniBindings.fileNext(child))
            assertFailsWith<IllegalStateException> { JniBindings.push(child,JniBindings.FILE,floatArrayOf(0f),0,1) }
            assertFailsWith<IllegalStateException> { JniBindings.finish(child,JniBindings.FILE) }
            val stale = child; release(child,JniBindings.FILE); child = 0L
            assertFailsWith<IllegalArgumentException> { JniBindings.closeHandle(stale,JniBindings.FILE) }
            assertFailsWith<IllegalArgumentException> { JniBindings.fileNext(stale) }
            val next = JniBindings.createSession(model,JniBindings.LIVE,code("en"),0)
            child = next
            assertNotEquals(stale,next)
            val empty = JniBindings.push(next,JniBindings.LIVE,FloatArray(1600),0,1600)
            assertNotNull(empty)
            val saved = empty.copyOf()
            val events = NativeEventParser().parse(utf8Output(empty,TransportOperation.PUSH))
            assertTrue(events.all { it is NativeEvent.Partial && it.open.isEmpty() && it.tail.isEmpty() })
            assertNotNull(JniBindings.finish(next,JniBindings.LIVE))
            assertContentEquals(saved,empty) // still owned after next native call
            release(next,JniBindings.LIVE); child = 0L
            // Optional paragraph setup is transactional: no registered handle on failure.
            assertFailsWith<IOException> { JniBindings.openModel(path(root,"en-es-it-pt.tzf"),path(root,"silero_vad.onnx"),path(root,"missing-para")) }
            assertEquals(initial+1,JniTestBindings.handleCount())
        } finally { if (child != 0L) runCatching { release(child,JniBindings.FILE) }.recoverCatching { release(child,JniBindings.LIVE) }.getOrThrow(); release(model,JniBindings.MODEL) }
        assertEquals(initial,JniTestBindings.handleCount())
        assertFailsWith<IllegalArgumentException> { JniBindings.modelLangCount(model) }
    }

    @Test fun rawLidFailuresAndNoDecisionAreDistinctFromNativeError() {
        val root = fixture(); val initial = JniTestBindings.handleCount()
        val data = File(models(root),"tinylid.bin").readBytes()
        val vad = File(models(root),"silero_vad.onnx").readBytes()
        assertFailsWith<IOException> { JniBindings.openLid(data,byteArrayOf(1,2,3)) }
        assertEquals(initial,JniTestBindings.handleCount())
        val handle = JniBindings.openLid(data,vad)
        try {
            val result = floatArrayOf(0.75f)
            assertFailsWith<IllegalArgumentException> { JniBindings.detect(handle,floatArrayOf(Float.NaN),0,1,code("en"),result) }
            assertFailsWith<IllegalArgumentException> { JniBindings.detect(handle,floatArrayOf(0f),0,1,code("en,,zh-Hans"),result) }
            assertFailsWith<IllegalArgumentException> { JniBindings.detect(handle,floatArrayOf(0f),0,1,code("en"),FloatArray(0)) }
            assertFailsWith<IllegalArgumentException> { JniBindings.detect(handle,FloatArray(480001),0,480001,code("en"),result) }
            val silence = pcm(root,"silence")
            assertNull(JniBindings.detect(handle,silence,0,silence.size,code("en,zh-Hans,yue"),result))
            assertTrue(result[0].isNaN())
            val speech = pcm(root,"en")
            assertEquals("en", utf8Output(JniBindings.detect(handle,speech,0,speech.size,code("en,zh-Hans,yue"),result)!!,TransportOperation.DETECT_LANGUAGE))
            assertTrue(result[0] in 0f..1f)
        } finally { release(handle,JniBindings.LID) }
        assertFailsWith<IllegalArgumentException> { JniBindings.detect(handle,floatArrayOf(0f),0,1,code("en"),FloatArray(1)) }
        assertEquals(initial,JniTestBindings.handleCount())
    }

    @Test fun rawRegistryCloseWhileNativeLeaseHeldRejectsAndOtherSessionWorks() {
        val root = fixture(); val initial = JniTestBindings.handleCount(); val model = openModel(root)
        val a = JniBindings.createSession(model,JniBindings.FILE,code("en"),0)
        var second = 0L
        val entered = CountDownLatch(1); val proceed = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val held = executor.submit { JniTestBindings.holdHandle(a,JniBindings.FILE,entered,proceed) }
        try {
            assertTrue(entered.await(10,TimeUnit.SECONDS))
            assertFailsWith<IllegalStateException> { JniBindings.closeHandle(a,JniBindings.FILE) }
            assertFailsWith<IllegalStateException> { JniBindings.closeHandle(model,JniBindings.MODEL) }
            // The first handle gate is held, but model reuse and another
            // independent session remain usable (no global inference gate).
            second = JniBindings.createSession(model,JniBindings.FILE,code("en"),0)
            JniBindings.finish(second,JniBindings.FILE)
            assertNull(JniBindings.fileNext(second))
            release(second,JniBindings.FILE); second = 0L
        } finally {
            proceed.countDown(); held.get(10,TimeUnit.SECONDS); executor.shutdown()
            if (second != 0L) release(second,JniBindings.FILE)
            release(a,JniBindings.FILE); release(model,JniBindings.MODEL)
        }
        assertEquals(initial,JniTestBindings.handleCount())
    }

    private fun reference(id: String): List<JsonObject> {
        val referenceRoot = File(checkNotNull(System.getProperty("tinyasr.jni.test.referenceRoot")))
        return File(referenceRoot,"$id.jsonl").readLines().map { Json.parseToJsonElement(it).jsonObject }
            .filter { it["round"]?.jsonPrimitive?.intOrNull == 2 }
    }
    private fun expectedFile(reference: List<JsonObject>) = reference.filter { it["kind"]?.jsonPrimitive?.content in setOf("file_next","file_finish") }
        .flatMap { NativeEventParser().parseFileUnits(it.getValue("data").toString()) }
    /** Test-only projection: compare native final confirmed units, not draft
     * append behavior or a new production text-assembly implementation. */
    private fun finalLive(events: List<NativeEvent>): List<TimedUnit> {
        var units = emptyList<TimedUnit>()
        for (event in events) when(event) {
            is NativeEvent.Commit -> units = units + event.units
            is NativeEvent.Replace -> units = event.units
            else -> Unit
        }
        return units
    }
    private fun expectedLive(reference: List<JsonObject>) = finalLive(reference.filter { it["kind"]?.jsonPrimitive?.content in setOf("session_push","session_finish") }
        .flatMap { NativeEventParser().parse(it.getValue("data").toString()) })
    private fun open(root: File, pack: String, withLid: Boolean = true) = JniTransport.open(
        File(models(root),pack).absolutePath,File(models(root),"silero_vad.onnx").absolutePath,
        File(models(root),"tinypar.tpar").absolutePath,
        if (withLid) File(models(root),"tinylid.bin").readBytes() else null,
        if (withLid) File(models(root),"silero_vad.onnx").readBytes() else null,
    )

    @Test fun realPinnedFileLiveLidAndReuseViaCommonLifecycle() = runTest {
        val root = fixture(); val initial = JniTestBindings.handleCount()
        val candidates = listOf("en","zh-Hans","yue")
        for ((id, language, pack) in listOf(Triple("en","en","en-es-it-pt.tzf"),Triple("zh","zh-Hans","zh.tzf"),Triple("yue","yue","yue.tzf"),Triple("silence","en","en-es-it-pt.tzf"))) {
            val transport = open(root,pack); val owner = SessionOwner(transport) { transport.close() }
            try {
                val info = transport.info(); assertEquals(10,info.abiVersion); assertTrue(info.supportsLid); assertContains(info.languages,language)
                val samples = pcm(root,id); val ref = reference(id)
                val lidRef = ref.single { it["kind"]?.jsonPrimitive?.content == "lid" }
                when (val decision = transport.detectLanguage(samples,candidates)) {
                    TransportLidResult.NoDecision -> assertEquals(0,lidRef.getValue("rc").jsonPrimitive.int)
                    is TransportLidResult.Candidate -> {
                        assertEquals(1,lidRef.getValue("rc").jsonPrimitive.int)
                        assertEquals(lidRef.getValue("language").jsonPrimitive.content,decision.language)
                        assertTrue(abs(lidRef.getValue("confidence").jsonPrimitive.float-decision.probability)<1e-5f)
                    }
                }
                val source = PcmInput.fromSamples(samples)
                suspend fun file(): List<TimedUnit> {
                    val units = mutableListOf<TimedUnit>()
                    val result = ingestPcm(owner,TransportRequest(TransportMode.FILE,language),info,source) { packet -> units += assertIs<TransportRead.FileUnits>(packet).units }
                    assertEquals(samples.size.toLong(),result.totalFrames)
                    return units
                }
                val file = file()
                assertEquals(expectedFile(ref),file,"$id file timed units")
                if (id == "en") assertEquals(file,file(),"same model reused with independent file session")
                val live = mutableListOf<NativeEvent>()
                val result = ingestPcm(owner,TransportRequest(TransportMode.LIVE,language),info,source) { packet -> live += assertIs<TransportRead.LiveEvents>(packet).events }
                assertEquals(samples.size.toLong(),result.totalFrames)
                val final = finalLive(live)
                // Live clock-dependent incremental timing is not asserted
                // equal to file timestamps; compare final units' text/join to
                // the same-mode round-2 pinned C reference.
                assertEquals(expectedLive(ref).map { it.text to it.joinPrevious },final.map { it.text to it.joinPrevious },"$id live final text/join")
                if (id == "silence") { assertTrue(file.isEmpty()); assertTrue(final.isEmpty()) }
                else { assertTrue(file.isNotEmpty()); assertTrue(final.isNotEmpty()) }
                println("JNI reference $id: fileUnits=${file.size}, liveFinalUnits=${final.size}, events=${live.size}")
            } finally { owner.close(); owner.close() }
            assertEquals(initial,JniTestBindings.handleCount())
        }
    }

    @Test fun realLongFixtureFileTailAndLiveReplaceAreOwned() = runTest {
        val root = fixture(); val initial = JniTestBindings.handleCount()
        val speech = pcm(root,"en"); val silence = pcm(root,"silence")
        val samples = FloatArray(4 * speech.size + 3 * silence.size)
        var offset = 0
        repeat(4) { i ->
            speech.copyInto(samples,offset); offset += speech.size
            if (i != 3) { silence.copyInto(samples,offset); offset += silence.size }
        }
        assertEquals(578560,offset) // same synthetic concatenation as G1-01
        val transport = open(root,"en-es-it-pt.tzf",false)
        val owner = SessionOwner(transport) { transport.close() }
        val ref = reference("en-repeat")
        try {
            val source = PcmInput.fromSamples(samples); val info = transport.info()
            val fileBatches = mutableListOf<List<TimedUnit>>()
            val file = ingestPcm(owner,TransportRequest(TransportMode.FILE,"en"),info,source) { fileBatches += assertIs<TransportRead.FileUnits>(it).units }
            assertEquals(samples.size.toLong(),file.totalFrames)
            assertEquals(listOf(17,17,17,17),fileBatches.map { it.size })
            assertEquals(expectedFile(ref),fileBatches.flatten())
            val live = mutableListOf<NativeEvent>()
            val result = ingestPcm(owner,TransportRequest(TransportMode.LIVE,"en"),info,source) { live += assertIs<TransportRead.LiveEvents>(it).events }
            assertEquals(samples.size.toLong(),result.totalFrames)
            assertTrue(live.any { it is NativeEvent.Replace && it.units.size == 68 })
            assertTrue(live.any { it is NativeEvent.End })
            assertEquals(expectedLive(ref).map { it.text to it.joinPrevious },finalLive(live).map { it.text to it.joinPrevious })
            println("JNI en-repeat: file batches ${fileBatches.map { it.size }}, live Replace 68, ordered EOU present")
        } finally { owner.close() }
        assertEquals(initial,JniTestBindings.handleCount())
    }

    @Test fun transportFailureMappingAndManagedRepeatFinishClose() = runTest {
        val root = fixture(); val initial = JniTestBindings.handleCount()
        assertEquals(TransportFailureKind.BACKEND, assertFailsWith<TransportFailure> {
            JniTransport.open(File(root,"missing").absolutePath,File(models(root),"silero_vad.onnx").absolutePath)
        }.kind)
        val transport = open(root,"en-es-it-pt.tzf",false); val owner = SessionOwner(transport) { transport.close() }
        try {
            assertEquals(TransportFailureKind.UNSUPPORTED,assertFailsWith<TransportFailure> { transport.detectLanguage(floatArrayOf(0f),listOf("en")) }.kind)
            assertEquals(TransportFailureKind.INVALID_REQUEST,assertFailsWith<TransportFailure> { owner.withSession(TransportRequest(TransportMode.FILE,"xx")) {} }.kind)
            owner.withSession(TransportRequest(TransportMode.LIVE,"en")) { s ->
                s.finish(); s.finish()
                s.next(); assertEquals(TransportRead.Drained,s.next()); assertEquals(TransportRead.Drained,s.next())
                s.close(); s.close()
            }
            assertEquals(initial+1,JniTestBindings.handleCount())
        } finally { owner.close(); owner.close() }
        assertEquals(initial,JniTestBindings.handleCount())
    }
}
