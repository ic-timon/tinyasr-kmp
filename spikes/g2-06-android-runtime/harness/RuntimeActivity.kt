// Test-only Android runtime harness pending #22. Pinned compiler friend
// path points to the exact nested code JAR of the final staged AAR.
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package spike.runtime

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import io.github.ictimon.tinyasr.internal.jni.JniTransport
import io.github.ictimon.tinyasr.internal.jni.AndroidTransport
import io.github.ictimon.tinyasr.internal.jni.AndroidRuntime
import io.github.ictimon.tinyasr.internal.jni.JniBindings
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
    return AndroidTransport.open("$modelDir/$pack", "$modelDir/silero_vad.onnx", "$modelDir/tinypar.tpar",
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
private val mismatches = mutableListOf<String>()
private fun recordMismatch(message: String) {
    mismatches += message
    report("MISMATCH $message")
}
private fun verify(condition: Boolean, message: String) {
    if (!condition) recordMismatch(message)
}
private fun compareUnits(id: String, mode: String, actual: List<TimedUnit>, expected: List<TimedUnit>) {
    val textJoin = actual.map { it.text to it.joinPrevious } == expected.map { it.text to it.joinPrevious }
    val timingChanges = actual.zip(expected).count { (a,b) -> a.start != b.start || a.end != b.end }
    var largest = Duration.ZERO
    for ((a,b) in actual.zip(expected)) largest = maxOf(largest, (a.start-b.start).absoluteValue, (a.end-b.end).absoluteValue)
    report("$id $mode actualUnits=${actual.size} expectedUnits=${expected.size} textJoinEqual=$textJoin timingChanges=$timingChanges alignedIndexLargestDelta=$largest")
    if (actual != expected) {
        val count=maxOf(actual.size,expected.size)
        for (index in 0 until count) {
            val a=actual.getOrNull(index); val e=expected.getOrNull(index)
            if(a!=e) report("$id $mode unit[$index] actual=$a expected=$e")
        }
        recordMismatch("$id $mode exact same-mode timed units differ")
    }
}
private fun compareLive(id: String, actual: List<NativeEvent>, reference: List<JsonObject>) {
    report("$id LIVE events=${actual.size} commit=${actual.count{it is NativeEvent.Commit}} partial=${actual.count{it is NativeEvent.Partial}} replace=${actual.count{it is NativeEvent.Replace}} eou=${actual.count{it is NativeEvent.End}}")
    compareUnits(id,"LIVE",confirmed(actual),expectedLive(reference))
}
private suspend fun probe(name: String, block: suspend () -> Unit) {
    try { block() }
    catch(e: CancellationException) { throw e }
    catch(e: Exception) { recordMismatch("$name exception ${e::class.java.name}: ${e.message}") }
}

// Actual raw JSON from packaged C JNI, before common decoder/reducer;
// same deterministic 1600-frame schedule, no additional native library.
private fun rawCapture(root: String, id: String, pack: String, language: String, samples: FloatArray,
                       fileExpected: List<TimedUnit>, liveExpected: List<TimedUnit>) {
    val modelDir="$root/models-粵語🙂"
    val model=JniBindings.openModel("$modelDir/$pack".encodeToByteArray(),
        "$modelDir/silero_vad.onnx".encodeToByteArray(),"$modelDir/tinypar.tpar".encodeToByteArray())
    try {
        for(mode in listOf(JniBindings.FILE,JniBindings.LIVE)) {
            val session=JniBindings.createSession(model,mode,language.encodeToByteArray(),0)
            val name=if(mode==JniBindings.FILE) "FILE" else "LIVE"
            val units=mutableListOf<TimedUnit>(); val events=mutableListOf<NativeEvent>()
            var callIndex=0
            fun capture(kind:String,phase:String,start:Int,count:Int,bytes:ByteArray?) {
                val raw=bytes?.decodeToString(throwOnInvalidSequence=true)
                val index=callIndex++
                rawFile?.appendText(buildJsonObject {
                    put("fixture",id); put("mode",name);put("kind",kind);put("call",index)
                    if(raw==null) put("raw",JsonNull) else put("raw",raw)
                }.toString()+"\n")
                scheduleFile?.appendText(buildJsonObject {
                    put("schema",2);put("fixture",id);put("mode",name);put("kind",kind);put("call",index)
                    put("phase",phase);put("frameStart",start);put("frameCount",count);put("frameEnd",start+count)
                    if(raw==null) put("raw",JsonNull) else put("raw",raw)
                }.toString()+"\n")
                if(raw!=null) {
                    if(mode==JniBindings.FILE) units+=NativeEventParser().parseFileUnits(raw)
                    else events+=NativeEventParser().parse(raw)
                }
            }
            fun drain(phase:String,end:Int) {
                repeat(4096) {
                    val bytes=JniBindings.fileNext(session)
                    capture("next",phase,end,0,bytes)
                    if(bytes==null) return
                }
                error("raw FILE drain exceeded bound")
            }
            try {
                var offset=0
                while(offset<samples.size) {
                    val count=minOf(1600,samples.size-offset)
                    capture("push","input",offset,count,JniBindings.push(session,mode,samples,offset,count))
                    offset+=count
                    if(mode==JniBindings.FILE) drain("input",offset)
                }
                capture("finish","finish",offset,0,JniBindings.finish(session,mode))
                if(mode==JniBindings.FILE) drain("finish",offset)
                val actual=if(mode==JniBindings.FILE) units else confirmed(events)
                val expected=if(mode==JniBindings.FILE) fileExpected else liveExpected
                verify(actual==expected,"$id raw $name differs from same-device production transport")
                report("$id raw $name packets=$callIndex finalUnits=${actual.size} transportEqual=${actual==expected}")
            } finally { JniBindings.closeHandle(session,mode) }
        }
    } finally { JniBindings.closeHandle(model,JniBindings.MODEL) }
}

private suspend fun actualReference(root: String, refRoot: String): List<TimedUnit>? {
    val candidates = listOf("en","zh-Hans","yue")
    var baseline:List<TimedUnit>?=null
    for ((id,language,pack) in listOf(Triple("en","en","en-es-it-pt.tzf"),Triple("zh","zh-Hans","zh.tzf"),Triple("yue","yue","yue.tzf"),Triple("silence","en","en-es-it-pt.tzf"))) {
      probe(id) {
        val transport=open(root,pack); val owner=SessionOwner(transport){transport.close()}
        val samples=pcm(root,id); val source=PcmInput.fromSamples(samples); val ref=reference(refRoot,id)
        var fileActual:List<TimedUnit>?=null; var liveActual:List<NativeEvent>?=null
        try {
            val info=transport.info(); check(info.abiVersion==10 && info.supportsLid && language in info.languages)
            val lid=ref.single{it["kind"]?.jsonPrimitive?.content=="lid"}
            probe("$id LID") {
                if (id=="en") {
                    for (bad in listOf("en,zh", "", "en us")) expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.detectLanguage(samples,listOf(bad))}
                    expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.detectLanguage(floatArrayOf(Float.NaN),candidates)}
                    expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.detectLanguage(FloatArray(480001),candidates)}
                }
                when(val decision=transport.detectLanguage(samples,candidates)) {
                    TransportLidResult.NoDecision -> { report("$id LID rc0"); check(lid.getValue("rc").jsonPrimitive.int==0) }
                    is TransportLidResult.Candidate -> {
                        report("$id LID decision=${decision.language} probability=${decision.probability}")
                        check(lid.getValue("rc").jsonPrimitive.int==1 && lid.getValue("language").jsonPrimitive.content==decision.language)
                        check(abs(lid.getValue("confidence").jsonPrimitive.float-decision.probability)<1e-5f)
                    }
                }
            }
            probe("$id FILE") {
                val actual=file(owner,info,language,source,samples.size).flatten()
                fileActual=actual
                compareUnits(id,"FILE",actual,expectedFile(ref))
                if(id=="en") {
                    baseline=actual
                    val repeat=file(owner,info,language,source,samples.size).flatten()
                    verify(repeat==actual,"en repeated same-device FILE output differs")
                    report("en repeated same-device FILE equal=${repeat==actual}")
                }
            }
            probe("$id LIVE") {
                val updates=live(owner,info,language,source,samples.size)
                liveActual=updates
                compareLive(id,updates,ref)
            }
        } finally { owner.close(); owner.close() }
        expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.info()}
        if(fileActual!=null && liveActual!=null) probe("$id raw") {
            rawCapture(root,id,pack,language,samples,checkNotNull(fileActual),confirmed(checkNotNull(liveActual)))
        }
      }
    }
    probe("en-repeat") {
        val en=pcm(root,"en"); val silence=pcm(root,"silence")
        val repeated=FloatArray(4*en.size+3*silence.size); var offset=0
        repeat(4){i->en.copyInto(repeated,offset);offset+=en.size;if(i!=3){silence.copyInto(repeated,offset);offset+=silence.size}}
        check(offset==578560)
        val t=open(root,"en-es-it-pt.tzf",false); val owner=SessionOwner(t){t.close()}
        var fileActual:List<TimedUnit>?=null; var liveActual:List<NativeEvent>?=null
        try {
            val info=t.info(); val source=PcmInput.fromSamples(repeated); val ref=reference(refRoot,"en-repeat")
            probe("en-repeat FILE") {
                val batches=file(owner,info,"en",source,repeated.size)
                fileActual=batches.flatten()
                report("en-repeat FILE batches ${batches.map{it.size}}")
                verify(batches.map{it.size}==listOf(17,17,17,17),"en-repeat FILE tail batch differs")
                compareUnits("en-repeat","FILE",batches.flatten(),expectedFile(ref))
            }
            probe("en-repeat LIVE") {
                val events=live(owner,info,"en",source,repeated.size)
                liveActual=events
                val replace=events.filterIsInstance<NativeEvent.Replace>().map{it.units.size}
                val eou=events.filterIsInstance<NativeEvent.End>().size
                report("en-repeat LIVE replaceSizes=$replace eou=$eou")
                verify(68 in replace && eou>0,"en-repeat LIVE Replace68/EOU missing")
                compareLive("en-repeat",events,ref)
            }
        } finally { owner.close() }
        if(fileActual!=null && liveActual!=null) probe("en-repeat raw") {
            rawCapture(root,"en-repeat","en-es-it-pt.tzf","en",repeated,checkNotNull(fileActual),confirmed(checkNotNull(liveActual)))
        }
    }
    return baseline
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
    expectedFailure(TransportFailureKind.BACKEND){AndroidTransport.open("/__nonexistent__","/__nonexistent__")}
    val modelDir="$root/models-粵語🙂"
    expectedFailure(TransportFailureKind.BACKEND){AndroidTransport.open("$modelDir/en-es-it-pt.tzf","$modelDir/silero_vad.onnx","$modelDir/missing-para")}
    expectedFailure(TransportFailureKind.BACKEND){AndroidTransport.open("$modelDir/en-es-it-pt.tzf","$modelDir/silero_vad.onnx",lidModel=read("$modelDir/tinylid.bin"),lidVad=byteArrayOf(1,2,3))}
    val reopened=open(root,"en-es-it-pt.tzf",false); val reopenedOwner=SessionOwner(reopened){reopened.close()}
    try {
        reopenedOwner.withSession(TransportRequest(TransportMode.FILE,"en")){s->
            s.finish();s.finish();check(s.next()==TransportRead.Drained);check(s.next()==TransportRead.Drained);s.close();s.close()
        }
    } finally {reopenedOwner.close()}
    report("actual Android ownership, concurrent independent leases, admitted-operation cancellation, repeated finish/close and reopen passed")
}

private const val TAG = "TinyASRRuntime"
private var reportFile: File? = null
private var rawFile: File? = null
private var scheduleFile: File? = null
private val reportGate = Any()
private fun report(line: String) = synchronized(reportGate) {
    Log.i(TAG, line)
    reportFile?.appendText(line+"\n")
}
private val pinned = mapOf(
    "models-粵語🙂/en-es-it-pt.tzf" to "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
    "models-粵語🙂/zh.tzf" to "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd",
    "models-粵語🙂/yue.tzf" to "a1976fee77ded43003a17bfd6c77645b264c79b3d09543e2bb07d26fa648132c",
    "models-粵語🙂/silero_vad.onnx" to "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
    "models-粵語🙂/tinylid.bin" to "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc",
    "models-粵語🙂/tinypar.tpar" to "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9",
    "pcm/en.f32le" to "06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f",
    "pcm/zh.f32le" to "0a61d6c89eefb984c3bbccde0fb95497e5a1b3508f3f2c70da9996a5faf5d695",
    "pcm/yue.f32le" to "113c076249fe0c8bae24544b93c0d3ba9a764ad3064e1fd2e67d663165f9af54",
    "pcm/silence.f32le" to "eec19bc6af0b3b6dfb97a08782c65f4bb3c3203e789a015d2008b0d689ad08be",
    "reference/en.jsonl" to "7d71a66d07181e481a5794a4e15df336d06d7b65af72de3879f59ccb1c9aadb2",
    "reference/zh.jsonl" to "63936d1c7b93800fc595d1d14e898441657c7c39123f5afeb1c3738ee6dfa000",
    "reference/yue.jsonl" to "8d8df54521a8d7ff9d5a4113afbe83ed6a1e390a3cc6b72a03c15573913b776e",
    "reference/silence.jsonl" to "97b94340951620838e4b5d950bd58aea8e0135979e323a635df6c670543bcb58",
    "reference/en-repeat.jsonl" to "8cf7670091785714e106e23bc86962c4dc3314e3c0e7afab9a2b371f613f4ece",
)
private fun verifyInputs(root: File) {
    check(root.isDirectory)
    for ((name, expected) in pinned) {
        val path=File(root,name)
        check(path.isFile && path.canonicalPath.startsWith(root.canonicalPath+"/"))
        val digest=MessageDigest.getInstance("SHA-256")
        path.inputStream().use { input ->
            val buffer=ByteArray(64*1024)
            var size=0L
            while (true) {
                val n=input.read(buffer)
                if(n<0) break
                size+=n
                check(size<=64L*1024*1024)
                digest.update(buffer,0,n)
            }
            check(size>0)
        }
        val actual=digest.digest().toHexString()
        check(actual==expected) { "fixture digest mismatch: $name" }
        report("VERIFIED $name $actual")
    }
}

private suspend fun lifecycleProbe(root: String, baseline: List<TimedUnit>?, transitions: Channel<String>) = coroutineScope {
    check(transitions.receive()=="start")
    val samples=pcm(root,"en")
    repeat(3) { index ->
        val cycle=index+1
        val transport=open(root,"en-es-it-pt.tzf",false)
        val owner=SessionOwner(transport){transport.close()}
        val ready=CompletableDeferred<ManagedSession>()
        val task=launch(Dispatchers.Default) {
            owner.withSession(TransportRequest(TransportMode.LIVE,"en")) { session ->
                session.push(samples.copyOfRange(0,1600))
                while(session.next()!=TransportRead.AwaitingInput) Unit
                ready.complete(session)
                awaitCancellation()
            }
        }
        try {
            val session=ready.await()
            report("LIFECYCLE_READY_STOP $cycle")
            check(transitions.receive()=="stop")
            owner.close(); task.join()
            check(task.isCancelled && session.state.value==SessionState.CLOSED)
            expectedFailure(TransportFailureKind.INVALID_REQUEST){transport.info()}
            report("BACKGROUND_CLOSED $cycle pssKiB=${Debug.getPss()} nativeHeap=${Debug.getNativeHeapAllocatedSize()}")
            check(transitions.receive()=="start")
            val reopened=open(root,"en-es-it-pt.tzf",false)
            val newOwner=SessionOwner(reopened){reopened.close()}
            try {
                val info=reopened.info()
                val actual=file(newOwner,info,"en",PcmInput.fromSamples(samples),samples.size).flatten()
                verify(baseline!=null && actual==baseline,"lifecycle $cycle same-device reopen result differs")
                report("lifecycle $cycle same-device FILE equal=${actual==baseline}")
            } finally { newOwner.close() }
            report("FOREGROUND_REOPENED $cycle pssKiB=${Debug.getPss()} nativeHeap=${Debug.getNativeHeapAllocatedSize()}")
        } finally { owner.close(); task.cancelAndJoin() }
    }
}
class RuntimeActivity : Activity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
    private val transitions=Channel<String>(capacity=8)
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).also { it.text="TinyASR Android runtime fixture; no microphone/network" })
        reportFile=File(filesDir,"runtime-report.txt").also { it.writeText("") }
        rawFile=File(filesDir,"raw-events.jsonl").also { it.writeText("") }
        scheduleFile=File(filesDir,"raw-schedule-v2.jsonl").also { it.writeText("") }
        scope.launch {
            try {
                val root=File(filesDir,"smoke")
                val ref=File(root,"reference")
                report("RUNTIME sku=${Build.SUPPORTED_64_BIT_ABIS.joinToString()} api=${Build.VERSION.SDK_INT} process64=${Process.is64Bit()} pageSize=${Os.sysconf(OsConstants._SC_PAGESIZE)}")
                verifyInputs(root)
                withTimeout(480_000) {
                    AndroidRuntime.ensureLoaded()
                    report("ABI10 packaged Android runtime admitted")
                    val baseline=actualReference(root.absolutePath,ref.absolutePath)
                    probe("ownership and cancellation"){ownershipAndCancellation(root.absolutePath)}
                    probe("foreground/background"){lifecycleProbe(root.absolutePath,baseline,transitions)}
                }
                report("ALL_PHASES_COMPLETE mismatchCount=${mismatches.size}")
                if(mismatches.isEmpty()) report("PASS Android actual packaged runtime/reference/lifecycle")
                else report("FAIL Android strict reference/lifecycle: ${mismatches.size} mismatches")
            } catch (failure: Throwable) {
                report("FAIL ${failure::class.java.name}: ${failure.message}")
                Log.e(TAG,"runtime harness failure",failure)
            }
        }
    }
    override fun onStart() { super.onStart(); check(transitions.trySend("start").isSuccess); report("ACTIVITY_START") }
    override fun onStop() { super.onStop(); check(transitions.trySend("stop").isSuccess); report("ACTIVITY_STOP") }
    override fun onDestroy() { scope.cancel(); transitions.close(); super.onDestroy() }
}
