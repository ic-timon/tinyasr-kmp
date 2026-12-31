package spike.sdkprobe

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

private const val PCM_BYTES = 482560
private const val PCM_SHA = "06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f"

/** One explicit instrumentation entry for an ordinary, private,
 * source-free artifact consumer. No default launch, recorder, runtime
 * permission action, network or transcript output. */
class SdkProbe : Instrumentation() {
    private var stage = "entry"
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val receipt = try {
            runBlocking { withTimeout(120_000) { checkSdk() } }
        } catch (e: Throwable) {
            // Fixed stage and exception type only; no exception messages,
            // recognized text, model/PCM content or private paths.
            val failure = "FAIL stage=$stage type=${e::class.simpleName ?: "unknown"}"
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("receipt",failure) })
            return
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("receipt",receipt) })
    }

    private suspend fun checkSdk():String {
        stage = "fixture"
        val app = targetContext.applicationContext
        val data = ByteArray(PCM_BYTES)
        app.assets.open("tinyasr-fixture/en.f32le").use { stream ->
            var at=0
            while(at<data.size) {
                val n=stream.read(data,at,data.size-at)
                check(n>0)
                at+=n
            }
            check(stream.read()==-1)
        }
        check(sha(data)==PCM_SHA)
        val samples=FloatArray(data.size/4).also {
            ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
        }

        stage = "model-store"
        val root=File(app.filesDir,"tinyasr-sdk-probe-models")
        check(root.mkdir()) // fresh private package only, never replace
        val packs=AndroidModelPacks(app)
        val modelSet=ModelSet.auto(packs.latin,packs.mandarin)
        val store=ModelStore(root.canonicalPath)
        val installed=store.install(modelSet)
        store.install(modelSet,ModelSource { error("verified content should be reused") })

        // Inspect only the new owned fixture store for aggregate evidence.
        val blobRoot=File(root,".tinyasr-blobs-v1")
        val blobs=checkNotNull(blobRoot.listFiles()).map { dir ->
            check(dir.isDirectory)
            val file=File(dir,"content")
            check(file.isFile && sha(file)==dir.name)
            dir.name to file.length()
        }.toMap()
        check(blobs==mapOf(
            "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3" to 36923569L,
            "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd" to 49852403L,
            "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31" to 2204103L,
            "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc" to 4443098L,
        ))
        val markers=checkNotNull(File(root,".tinyasr-packs-v1").listFiles())
        check(markers.map{it.name}.toSet()==setOf("common","latin","mandarin").map{
            "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-v2-$it"
        }.toSet() && markers.all {File(it,"manifest").isFile})
        var owner:TinyAsr?=null
        var fileUnits=0
        var liveUnits=0
        withTinyAsr(installed) { asr ->
            owner=asr
            stage="abi"
            check(asr.capabilities.upstreamApiVersion==10 && asr.capabilities.supportsLanguageDetection)
            stage="file"
            val file=asr.transcribe(PcmSource.fromSamples(samples),Language.English)
            val autoFile=asr.transcribe(PcmSource.fromSamples(samples),Language.auto())
            check(file.completion==Completion.SPEECH && file.units.isNotEmpty())
            check(autoFile.completion==Completion.SPEECH && autoFile.language==Language.English.code)
            check(autoFile.units==file.units)
            fileUnits=file.units.size

            stage="live"
            val direct=asr.recognize(PcmSource.fromSamples(samples),Language.English).toList()
            val auto=asr.recognize(PcmSource.fromSamples(samples)).toList()
            check(auto.last().completion==Completion.SPEECH && auto.last().language==Language.English.code)
            check(auto.last().confirmed==direct.last().confirmed && auto.last().confirmed.isNotEmpty())
            for (updates in listOf(direct,auto)) {
                check(updates.zipWithNext().all { (a,b)->a.revision<b.revision })
                check(updates.count {it.completion!=null}==1 && updates.last().completion==Completion.SPEECH)
            }
            liveUnits=auto.last().confirmed.size

            stage="cancel"
            coroutineScope {
                val admitted=CompletableDeferred<Unit>()
                var terminal=false
                val pending=launch {
                    asr.recognize(PcmSource.singleUse(flow {
                        emit(PcmChunk.copyOf(0,samples.copyOf(1600)))
                        admitted.complete(Unit)
                        awaitCancellation()
                    }),Language.English).collect { if(it.completion!=null)terminal=true }
                }
                withTimeout(10_000){admitted.await()}
                pending.cancelAndJoin()
                check(!terminal)
            }
            stage="reuse"
            val reuse=asr.transcribe(PcmSource.fromSamples(FloatArray(1600)),Language.English)
            check(reuse.completion==Completion.NO_SPEECH)
            stage="close"
        }
        stage="closed"
        check(runCatching {owner!!.transcribe(PcmSource.fromSamples(samples),Language.English)}.exceptionOrNull() is AsrException.Closed)
        owner!!.close()
        return "PASS abi=10 fileUnits=$fileUnits liveUnits=$liveUnits fileAutoExact=true liveAutoExact=true cancelNoTerminal=true reuseSilence=true closed=true blobs=${blobs.size} decodedBytes=${blobs.values.sum()} markers=${markers.size}"
    }

    private fun sha(bytes:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(bytes).hex()
    private fun sha(file:File):String {
        val hash=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream->
            val chunk=ByteArray(65536)
            while(true){val n=stream.read(chunk);if(n<0)break;check(n>0);hash.update(chunk,0,n)}
        }
        return hash.digest().hex()
    }
    private fun ByteArray.hex()=joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
}
