// Test-only source-free JVM consumer of internal API pending facade #22.
// Scratch-only -Xfriend-paths targets the published JVM JAR.
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.Callable
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import io.github.ictimon.tinyasr.internal.jni.JniTransport
import io.github.ictimon.tinyasr.internal.jni.JvmTransport
import io.github.ictimon.tinyasr.internal.jni.JvmRuntime
import io.github.ictimon.tinyasr.internal.events.*
import io.github.ictimon.tinyasr.internal.lifecycle.*
import io.github.ictimon.tinyasr.internal.pcm.*
import io.github.ictimon.tinyasr.internal.transport.*
import kotlin.math.abs
import kotlin.time.Duration

private fun read(path: String): ByteArray = File(path).let {
    check(it.length() in 1..64L*1024*1024)
    it.readBytes()
}
private fun pcm(root: String, id: String): FloatArray {
    val b = read("$root/pcm/$id.f32le")
    check(b.size % 4 == 0)
    return FloatArray(b.size / 4) { i ->
        val j = i * 4
        Float.fromBits((b[j].toInt() and 255) or ((b[j+1].toInt() and 255) shl 8) or ((b[j+2].toInt() and 255) shl 16) or ((b[j+3].toInt() and 255) shl 24))
    }
}
private fun reference(root: String, id: String): List<JsonObject> = read("$root/$id.jsonl").decodeToString(throwOnInvalidSequence=true)
    .lineSequence().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }
    .filter { it["round"]?.jsonPrimitive?.intOrNull == 2 }.toList()
private fun expectedFile(ref: List<JsonObject>) = ref.filter { it["kind"]?.jsonPrimitive?.content in setOf("file_next","file_finish") }
    .flatMap { NativeEventParser().parseFileUnits(it.getValue("data").toString()) }
private fun confirmed(events: List<NativeEvent>): List<TimedUnit> {
    var units = emptyList<TimedUnit>()
    for (event in events) when(event) {
        is NativeEvent.Commit -> units = units + event.units
        is NativeEvent.Replace -> units = event.units
        else -> Unit
    }
    return units
}
private fun expectedLive(ref: List<JsonObject>) = confirmed(ref.filter { it["kind"]?.jsonPrimitive?.content in setOf("session_push","session_finish") }
    .flatMap { NativeEventParser().parse(it.getValue("data").toString()) })
private fun open(root: String, pack: String, withLid: Boolean = true): JniTransport {
    val modelDir = "$root/models-粵語🙂"
    return JvmTransport.open("$modelDir/$pack", "$modelDir/silero_vad.onnx", "$modelDir/tinypar.tpar",
        if (withLid) read("$modelDir/tinylid.bin") else null,
        if (withLid) read("$modelDir/silero_vad.onnx") else null)
}
private suspend fun expectedFailure(kind: TransportFailureKind, block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    check(failure is TransportFailure && failure.kind == kind) { "expected $kind, got ${failure?.let { it::class.simpleName }}" }
}
private suspend fun file(owner: SessionOwner, info: TransportInfo, language: String, source: PcmInput, count: Int): List<List<TimedUnit>> {
    val batches = mutableListOf<List<TimedUnit>>()
    val result = ingestPcm(owner,TransportRequest(TransportMode.FILE,language),info,source) { batches += (it as TransportRead.FileUnits).units }
    check(result.totalFrames == count.toLong())
    return batches
}
private suspend fun live(owner: SessionOwner, info: TransportInfo, language: String, source: PcmInput, count: Int): List<NativeEvent> {
    val events = mutableListOf<NativeEvent>()
    val result = ingestPcm(owner,TransportRequest(TransportMode.LIVE,language),info,source) { events += (it as TransportRead.LiveEvents).events }
    check(result.totalFrames == count.toLong())
    return events
}
private fun compareLive(id: String, actual: List<NativeEvent>, reference: List<JsonObject>) {
    val final = confirmed(actual); val expected = expectedLive(reference)
    check(final.map { it.text to it.joinPrevious } == expected.map { it.text to it.joinPrevious }) { "$id LIVE final text/join differs" }
    val timingChanges = final.zip(expected).count { (a,b) -> a.start != b.start || a.end != b.end }
    var largest = Duration.ZERO
    for ((a,b) in final.zip(expected)) largest = maxOf(largest, (a.start-b.start).absoluteValue, (a.end-b.end).absoluteValue)
    println("$id LIVE final timed units=${final.size}, timingChanges=$timingChanges, largestDelta=$largest; events=${actual.size}")
    // Compare same-model same-mode final timings (not FILE vs LIVE or wall-clock partial cadence).
    check(final == expected) { "$id LIVE same-mode final timed units differ" }
}
private suspend fun actualReference(root: String, refRoot: String) {
    val candidates = listOf("en","zh-Hans","yue")
    for ((id,language,pack) in listOf(Triple("en","en","en-es-it-pt.tzf"),Triple("zh","zh-Hans","zh.tzf"),Triple("yue","yue","yue.tzf"),Triple("silence","en","en-es-it-pt.tzf"))) {
        val transport=open(root,pack); val owner=SessionOwner(transport){transport.close()}
        try {
            val info=transport.info(); check(info.abiVersion==10 && info.supportsLid && language in info.languages)
            val samples=pcm(root,id); val source=PcmInput.fromSamples(samples); val ref=reference(refRoot,id)
            val lid=ref.single{it["kind"]?.jsonPrimitive?.content=="lid"}
            if (id=="en") {
                for (bad in listOf("en,zh", "", "en us")) expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.detectLanguage(samples,listOf(bad))}
                expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.detectLanguage(floatArrayOf(Float.NaN),candidates)}
                expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.detectLanguage(FloatArray(480001),candidates)}
            }
            when(val decision=transport.detectLanguage(samples,candidates)) {
                TransportLidResult.NoDecision -> check(lid.getValue("rc").jsonPrimitive.int==0)
                is TransportLidResult.Candidate -> {
                    check(lid.getValue("rc").jsonPrimitive.int==1)
                    check(lid.getValue("language").jsonPrimitive.content==decision.language)
                    check(abs(lid.getValue("confidence").jsonPrimitive.float-decision.probability)<1e-5f)
                }
            }
            val actual=file(owner,info,language,source,samples.size).flatten()
            check(actual==expectedFile(ref)) { "$id FILE timed units differ" }
            if(id=="en") check(file(owner,info,language,source,samples.size).flatten()==actual)
            val updates=live(owner,info,language,source,samples.size)
            compareLive(id,updates,ref)
            println("$id FILE timed units=${actual.size}; LID rc/code/confidence matched")
        } finally { owner.close(); owner.close() }
        expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.info()}
    }
    val en=pcm(root,"en"); val silence=pcm(root,"silence")
    val repeated=FloatArray(4*en.size+3*silence.size); var offset=0
    repeat(4){i->en.copyInto(repeated,offset);offset+=en.size;if(i!=3){silence.copyInto(repeated,offset);offset+=silence.size}}
    check(offset==578560)
    val t=open(root,"en-es-it-pt.tzf",false); val owner=SessionOwner(t){t.close()}
    try {
        val info=t.info(); val source=PcmInput.fromSamples(repeated); val ref=reference(refRoot,"en-repeat")
        val batches=file(owner,info,"en",source,repeated.size)
        check(batches.map{it.size}==listOf(17,17,17,17) && batches.flatten()==expectedFile(ref))
        val events=live(owner,info,"en",source,repeated.size)
        check(events.any{it is NativeEvent.Replace && it.units.size==68} && events.any{it is NativeEvent.End})
        compareLive("en-repeat",events,ref)
        println("en-repeat FILE batches ${batches.map{it.size}}, LIVE Replace68 and EOU")
    } finally {owner.close()}
}

private suspend fun ownershipAndCancellation(root: String) = coroutineScope {
    val t=open(root,"en-es-it-pt.tzf",false)
    val raw=t.create(TransportRequest(TransportMode.FILE,"en"))
    expectedFailure(TransportFailureKind.INVALID_REQUEST){t.close()} // no parent free while child exists
    expectedFailure(TransportFailureKind.INVALID_REQUEST){raw.push(floatArrayOf(Float.NaN))}
    raw.close(); raw.close()
    expectedFailure(TransportFailureKind.INVALID_REQUEST){raw.next()}
    expectedFailure(TransportFailureKind.INVALID_REQUEST){t.create(TransportRequest(TransportMode.FILE,"xx"))}
    expectedFailure(TransportFailureKind.UNSUPPORTED){t.detectLanguage(floatArrayOf(0f),listOf("en"))}
    // Actual independent sessions on two Default coroutines. Hold both
    // leases after actual native push and drain, then owner cancels them.
    val owner=SessionOwner(t){t.close()}
    val readyA=CompletableDeferred<ManagedSession>(); val readyB=CompletableDeferred<ManagedSession>()
    suspend fun runLease(signal:CompletableDeferred<ManagedSession>) {
        owner.withSession(TransportRequest(TransportMode.FILE,"en")){s->
            s.push(FloatArray(1600)); while(s.next()!=TransportRead.AwaitingInput) Unit
            signal.complete(s)
            awaitCancellation()
        }
    }
    val first=launch(Dispatchers.Default){runLease(readyA)}; val second=launch(Dispatchers.Default){runLease(readyB)}
    val unrelated=launch{awaitCancellation()}
    val a=readyA.await(); val b=readyB.await()
    check(a !== b)
    expectedFailure(TransportFailureKind.INVALID_REQUEST){t.close()}
    owner.close(); first.join(); second.join()
    check(first.isCancelled && second.isCancelled && unrelated.isActive)
    check(a.state.value==SessionState.CLOSED && b.state.value==SessionState.CLOSED)
    expectedFailure(TransportFailureKind.INVALID_REQUEST){t.info()}
    unrelated.cancelAndJoin()
    // Actual child wrapped with test-only deterministic barrier *inside*
    // managed admitted native operation; C itself still runs after release.
    // No claim of interrupting a frame already executing within Rust.
    val actual=open(root,"en-es-it-pt.tzf",false)
    val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>(); val didPush=CompletableDeferred<Unit>()
    val wrapper=object:RecognitionTransport by actual {
        override suspend fun create(request:TransportRequest):TransportSession {
            val child=actual.create(request)
            return object:TransportSession by child {
                override suspend fun push(pcm:FloatArray) { entered.complete(Unit); proceed.await(); child.push(pcm); didPush.complete(Unit) }
            }
        }
    }
    val scoped=SessionOwner(wrapper){actual.close()}
    val task=launch(Dispatchers.Default){scoped.withSession(TransportRequest(TransportMode.LIVE,"en")){s->s.push(FloatArray(1600)); error("cancelled push returned success")}}
    entered.await()
    val closing=launch(start=CoroutineStart.UNDISPATCHED){scoped.close()}
    check(!closing.isCompleted)
    proceed.complete(Unit)
    didPush.await(); task.join(); closing.join()
    check(task.isCancelled)
    expectedFailure(TransportFailureKind.INVALID_REQUEST){actual.info()}
    // Failed opens (paths and partial LID setup), followed by viable reopen.
    expectedFailure(TransportFailureKind.BACKEND){JvmTransport.open("/__nonexistent__","/__nonexistent__")}
    val modelDir="$root/models-粵語🙂"
    expectedFailure(TransportFailureKind.BACKEND){JvmTransport.open("$modelDir/en-es-it-pt.tzf","$modelDir/silero_vad.onnx","$modelDir/missing-para")}
    expectedFailure(TransportFailureKind.BACKEND){JvmTransport.open("$modelDir/en-es-it-pt.tzf","$modelDir/silero_vad.onnx",lidModel=read("$modelDir/tinylid.bin"),lidVad=byteArrayOf(1,2,3))}
    val reopened=open(root,"en-es-it-pt.tzf",false); val reopenedOwner=SessionOwner(reopened){reopened.close()}
    try {
        reopenedOwner.withSession(TransportRequest(TransportMode.FILE,"en")){s->
            s.finish();s.finish();check(s.next()==TransportRead.Drained);check(s.next()==TransportRead.Drained);s.close();s.close()
        }
    } finally {reopenedOwner.close()}
    println("actual JVM ownership, concurrent independent leases, admitted-operation cancellation, repeated finish/close and reopen passed")
}

private fun loadFromPackageConcurrently() {
    val temp = Path.of(System.getProperty("java.io.tmpdir"))
    fun pending() = Files.list(temp).use { stream -> stream.filter { it.fileName.toString().startsWith("tinyasr-jni-") }.count() }
    val before = pending()
    val pool = Executors.newFixedThreadPool(6)
    try {
        pool.invokeAll(List(12) { Callable { JvmRuntime.ensureLoaded() } }).forEach { it.get() }
    } finally { pool.shutdownNow() }
    check(pending() == before) { "extraction left files after loading" }
    JvmRuntime.ensureLoaded()
    println("Concurrent first load (12 calls), repeat and cleanup passed")
    // Two independent, disposable classloaders, each resolving the real
    // same JAR and dependencies, not the parent application's bindings.
    val urls = System.getProperty("java.class.path").split(File.pathSeparator)
        .map { File(it).toURI().toURL() }.toTypedArray()
    repeat(2) {
        URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { child ->
            val type = child.loadClass("io.github.ictimon.tinyasr.internal.jni.JvmRuntime")
            check(type.classLoader === child)
            type.getMethod("ensureLoaded").invoke(type.getField("INSTANCE").get(null))
            val bindings = child.loadClass("io.github.ictimon.tinyasr.internal.jni.JniBindings")
            check(bindings.getMethod("version").invoke(bindings.getField("INSTANCE").get(null)) == 10)
        }
    }
    val negativeDir = File(checkNotNull(System.getenv("TINYASR_JVM_CHECK_NEGATIVE_JARS")))
    for (kind in listOf("missing", "manifest", "digest", "arch", "duplicate")) {
        val altered = negativeDir.resolve("$kind.jar").toURI().toURL()
        URLClassLoader(arrayOf(altered, *urls), ClassLoader.getPlatformClassLoader()).use { child ->
            val type = child.loadClass("io.github.ictimon.tinyasr.internal.jni.JvmRuntime")
            check(type.protectionDomain.codeSource.location == altered)
            val instance = type.getField("INSTANCE").get(null)
            // Failed admission cached; repeat cannot load a different binary.
            repeat(2) {
                val failure = runCatching { type.getMethod("ensureLoaded").invoke(instance) }.exceptionOrNull()
                val cause = (failure as? java.lang.reflect.InvocationTargetException)?.cause
                check(cause?.javaClass?.name == "io.github.ictimon.tinyasr.internal.transport.TransportFailure") { "$kind accepted or unexpected failure: $failure" }
                check(cause.javaClass.getMethod("getKind").invoke(cause).toString() == "UNSUPPORTED")
            }
        }
    }
    // General classpath search would pick this malicious resource-only
    // shadow first; same-code-source lookup must skip it.
    URLClassLoader(arrayOf(negativeDir.resolve("shadow.jar").toURI().toURL(), *urls), ClassLoader.getPlatformClassLoader()).use { child ->
        val type = child.loadClass("io.github.ictimon.tinyasr.internal.jni.JvmRuntime")
        check(type.protectionDomain.codeSource.location != negativeDir.resolve("shadow.jar").toURI().toURL())
        type.getMethod("ensureLoaded").invoke(type.getField("INSTANCE").get(null))
    }
    val testRoot = Files.createTempDirectory(temp.toRealPath(), "tinyasr-check-")
    val unsafe = Files.createDirectory(testRoot.resolve("unsafe"))
    val nested = Files.createDirectory(unsafe.resolve("private"),
        java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")))
    Files.setAttribute(unsafe, "unix:mode", 0x1ff)
    val originalTemp = System.getProperty("java.io.tmpdir")
    try {
        for (candidate in listOf(unsafe, nested)) {
            System.setProperty("java.io.tmpdir", candidate.toString())
            URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { child ->
                val type = child.loadClass("io.github.ictimon.tinyasr.internal.jni.JvmRuntime")
                val instance = type.getField("INSTANCE").get(null)
                repeat(2) {
                    val failure = runCatching { type.getMethod("ensureLoaded").invoke(instance) }.exceptionOrNull()
                    val cause = (failure as? java.lang.reflect.InvocationTargetException)?.cause
                    check(cause?.javaClass?.name == "io.github.ictimon.tinyasr.internal.transport.TransportFailure")
                    check(cause.javaClass.getMethod("getKind").invoke(cause).toString() == "UNSUPPORTED")
                }
            }
            check(Files.list(candidate).use { it.count() } == if (candidate == unsafe) 1L else 0L)
        }
    } finally {
        System.setProperty("java.io.tmpdir", originalTemp)
        Files.setAttribute(unsafe, "unix:mode", 0x1c0)
        Files.delete(nested); Files.delete(unsafe); Files.delete(testRoot)
    }
    check(pending() == before)
    println("Two separate classloader loads, five malformed JARs/repeated failure, resource shadow rejection, unsafe temp roots/ancestors and cleanup passed")
}

fun main() = runBlocking {
    val root=checkNotNull(System.getenv("TINYASR_JVM_CHECK_FIXTURES")) { "explicit verified local fixture directory required" }
    val refRoot=checkNotNull(System.getenv("TINYASR_JVM_CHECK_REFERENCE")) { "explicit pinned C reference directory required" }
    loadFromPackageConcurrently()
    withTimeout(90_000) { actualReference(root,refRoot); ownershipAndCancellation(root) }
    println("PASS source-free independent JVM consumer: internal transport/reference/lifecycle")
}
