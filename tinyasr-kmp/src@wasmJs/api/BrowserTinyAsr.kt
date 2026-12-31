@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.github.ictimon.tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.js.JsAny
import kotlin.js.Promise
import io.github.ictimon.tinyasr.internal.transport.*
import io.github.ictimon.tinyasr.internal.pcm.PcmFailure

/** An explicitly supplied browser Blob/File or owned ArrayBuffer. The
 * browser cache/Worker transfers owned bytes; no implicit URL fetching. */
class BrowserBytes private constructor(internal val value: JsAny) {
    companion object {
        fun fromBlob(value: JsAny): BrowserBytes {
            if (!isBlob(value)) throw AsrException.InvalidInput("browser Blob/File required")
            return BrowserBytes(value)
        }
        fun fromOwnedArrayBuffer(value: JsAny): BrowserBytes {
            if (!isBuffer(value)) throw AsrException.InvalidInput("owned browser ArrayBuffer required")
            return BrowserBytes(value)
        }
    }
}
fun interface BrowserByteSource {
    suspend fun load(asset: PackAsset): BrowserBytes
}
enum class BrowserCachePolicy { Prefer, Required, None }

/** Provisional private browser integration. The host supplies same-origin
 * SDK module and Worker locations, pinned Wasm bytes and explicit model
 * source; no model paths, hidden network, or implicit capture. */
data class BrowserTinyAsrConfig(
    val moduleUrl: String,
    val workerUrl: String,
    val wasm: BrowserBytes,
    val pack: ModelPack,
    val source: BrowserByteSource? = null,
    val cacheNamespace: String,
    val cachePolicy: BrowserCachePolicy = BrowserCachePolicy.Prefer,
    val maxCacheBytes: Int = 256 * 1024 * 1024,
    val timeoutMs: Int = 120_000,
)

@JsFun("(v) => v instanceof Blob")
private external fun isBlob(v: JsAny): Boolean
@JsFun("(v) => v instanceof ArrayBuffer")
private external fun isBuffer(v: JsAny): Boolean
@JsFun("""(url,worker,namespace,policy,capacity,timeout) => {
    let timer;
    const loaded=Promise.resolve().then(() => {
        const u=new URL(url,globalThis.location.href);
        if(u.origin!==globalThis.location.origin || !["http:","https:"].includes(u.protocol)) {
            const e=new Error("explicit same-origin SDK module required"); e.code="unsupported"; throw e;
        }
        return import(u.href);
    });
    const limit=new Promise((_,reject)=>{timer=setTimeout(()=>{
        const e=new Error("browser SDK module import timed out");e.code="timeout";reject(e);
    },timeout);});
    // If an explicit dynamic import settles late, do not create an orphan
    // Worker/store after the scoped host acquisition has already failed.
    return Promise.race([loaded,limit]).then(m=>m.createHost(worker,namespace,policy,capacity,timeout))
      .then(value=>({value}),e=>({code:e?.code||"worker",message:e?.message||"browser host failed"}))
      .finally(()=>clearTimeout(timer));
}""")
private external fun jsHost(url: String, worker: String, namespace: String, policy: String, capacity: Int, timeout: Int): Promise<JsAny>
@JsFun("""(host,op,data) => Promise.resolve().then(()=>host.call(op,data))
    .then(value=>({value:value??null}),e=>({code:e?.code||"worker",message:e?.message||"browser operation failed"}))""")
private external fun jsCall(host: JsAny, op: String, data: JsAny): Promise<JsAny>
@JsFun("(r) => r.code ?? null")
private external fun jsCode(r: JsAny): String?
@JsFun("(r) => r.message ?? null")
private external fun jsMessage(r: JsAny): String?
@JsFun("(r) => r.value ?? null")
private external fun jsValue(r: JsAny): JsAny?
@JsFun("() => ({})")
private external fun emptyObject(): JsAny
@JsFun("(source) => ({source})")
private external fun sourceObject(source: JsAny): JsAny
@JsFun("(json,source) => ({asset:JSON.parse(json),source})")
private external fun assetObject(json: String, source: JsAny?): JsAny
@JsFun("(asr,vad,paragraph) => ({asr,vad,paragraph})")
private external fun modelObject(asr: JsAny, vad: JsAny, paragraph:JsAny?): JsAny
@JsFun("(model,mode,language,beam,title,description,caption,score) => ({model,mode,language,beam,context:{title,description,caption,score}})")
private external fun createObject(model: Int, mode: String, language: String, beam: Int, title:String?,description:String?,caption:String?,score:Float): JsAny
@JsFun("(handle) => ({handle})")
private external fun handleObject(handle: Int): JsAny
@JsFun("(handle,n,get) => {const pcm=new Float32Array(n);for(let i=0;i<n;i++)pcm[i]=get(i);return {handle,pcm};}")
private external fun pcmObject(handle: Int, n: Int, get: (Int) -> Float): JsAny
@JsFun("(v) => JSON.stringify(v)")
private external fun jsonObject(v: JsAny): String
@JsFun("(v) => v.packet ?? null")
private external fun packetValue(v: JsAny): String?
@JsFun("(v) => v.drained === true")
private external fun drainedValue(v: JsAny): Boolean

private class BrowserFailure(val code: String, message: String) : Exception(message)

private suspend fun result(promise: Promise<JsAny>): JsAny {
    val envelope = promise.await<JsAny>()
    val code = jsCode(envelope)
    if (code != null) throw BrowserFailure(code, jsMessage(envelope) ?: "browser operation failed")
    return jsValue(envelope) ?: throw BrowserFailure("worker", "browser response missing")
}

private fun browserError(failure: BrowserFailure): AsrException = when (failure.code) {
    "unsupported" -> AsrException.Unsupported(failure.message ?: "browser unsupported")
    "missing" -> AsrException.ModelMissing("browser model source required")
    "corrupt" -> AsrException.ModelCorrupt("browser model integrity differs")
    "invalid" -> AsrException.InvalidInput("invalid browser model input")
    "source", "storage", "model" -> AsrException.ModelUnavailable("browser model unavailable")
    else -> AsrException.Protocol("browser transport failed")
}

private fun PackAsset.browserJson(): String {
    val max = 64L * 1024 * 1024
    if (sizeBytes !in 1..max || gzip?.sizeBytes?.let { it !in 1..max } == true)
        throw AsrException.InvalidInput("browser model asset exceeds size limit")
    return buildJsonObject {
        put("name", name)
        put("sizeBytes", sizeBytes)
        put("sha256", sha256)
        gzip?.let { put("gzip", buildJsonObject {
            put("sizeBytes", it.sizeBytes)
            put("sha256", it.sha256)
        }) }
    }.toString()
}

private fun JsonObject.number(name: String): Int = get(name)?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
    ?: throw BrowserFailure("worker", "invalid browser numeric response")
private fun response(value: JsAny): JsonObject = try { Json.parseToJsonElement(jsonObject(value)).jsonObject }
    catch (_: Exception) { throw BrowserFailure("worker", "invalid browser model response") }

/** Open one explicit ASR+VAD pack on the private development Web runtime.
 * Auto, LID, multi-pack and common local filesystem
 * ModelStore are not silently emulated in this first browser slice. */
suspend fun openTinyAsr(config: BrowserTinyAsrConfig): TinyAsr {
    val pack = config.pack
    val roles=pack.assets.map { it.role }.toSet()
    if (pack.dependencies.isNotEmpty() || pack.source != null ||
        !roles.containsAll(setOf(ModelRole.ASR,ModelRole.VAD)) ||
        roles.any { it !in setOf(ModelRole.ASR,ModelRole.VAD,ModelRole.PARAGRAPH) })
        throw AsrException.Unsupported("browser explicit ASR/VAD and optional paragraph pack required")
    // Validate before launching a Worker or asking a host source.
    ModelManifest(pack.revision, pack.languages, pack.assets.map { it.file() })
    pack.assets.forEach { it.browserJson() }
    if (pack.languages.isEmpty() || config.moduleUrl.isBlank() || config.workerUrl.isBlank() ||
        config.maxCacheBytes !in 1..(512 * 1024 * 1024) || config.timeoutMs !in 1..600_000 ||
        !Regex("[A-Za-z0-9_-]{1,64}").matches(config.cacheNamespace))
        throw AsrException.InvalidInput("invalid browser configuration")
    return browserOpening(config) { runtime ->
        val asr = runtime.asset(pack.assets.single { it.role == ModelRole.ASR })
        val vad = runtime.asset(pack.assets.single { it.role == ModelRole.VAD })
        val paragraph = pack.assets.singleOrNull { it.role==ModelRole.PARAGRAPH }?.let { runtime.asset(it) }
        val opened = runtime.admit("open", modelObject(asr, vad, paragraph))
        val data = response(opened)
        val codes = data["languages"]?.jsonArray?.map { it.jsonPrimitive.content }
            ?: throw BrowserFailure("worker", "missing browser model languages")
        if (codes.isEmpty() || codes.distinct().size != codes.size || codes.map(::LanguageCode).toSet() != pack.languages.toSet())
            throw AsrException.ModelRevisionMismatch("actual browser model languages differ from pack")
        val chunkMs = data.number("chunkMs")
        if (chunkMs !in 1..4096) throw BrowserFailure("worker", "invalid browser model chunk")
        val info = TransportInfo(10, codes, codes.associateWith { chunkMs * 16 }, 65536, false)
        val transport = BrowserTransport(runtime.host, data.number("handle"), info)
        LocalTinyAsr(PlatformModel(transport, transport::dispose), info)
    }
}

private class BrowserOpening(val host: JsAny, private val source: BrowserByteSource?, private val caller: kotlin.coroutines.CoroutineContext) {
    // Once admitted, settle the operation so its owner can be released.
    suspend fun admit(op: String, data: JsAny): JsAny {
        caller.ensureActive()
        try { return withContext(NonCancellable) { result(jsCall(host, op, data)) } }
        finally { caller.ensureActive() }
    }
    suspend fun asset(record: PackAsset): JsAny {
        val json = record.browserJson()
        return try { admit("asset", assetObject(json, null)) }
        catch (failure: BrowserFailure) {
            caller.ensureActive()
            if (failure.code != "missing" || source == null) throw failure
            val supplied = try { source.load(record) }
            catch (failure: CancellationException) { throw failure }
            catch (failure: AsrException) { throw failure }
            catch (_: Exception) { throw AsrException.ModelUnavailable("browser model source failed") }
            finally { caller.ensureActive() }
            admit("asset", assetObject(json, supplied.value))
        }
    }
}

private suspend fun <T> browserOpening(config: BrowserTinyAsrConfig, block: suspend (BrowserOpening) -> T): T {
    var host: JsAny? = null
    val caller = currentCoroutineContext()
    try {
        caller.ensureActive()
        try {
            withContext(NonCancellable) {
                host = result(jsHost(config.moduleUrl, config.workerUrl, config.cacheNamespace,
                    config.cachePolicy.name.lowercase(), config.maxCacheBytes, config.timeoutMs))
            }
        } finally { caller.ensureActive() }
        val runtime = BrowserOpening(checkNotNull(host), config.source, caller)
        runtime.admit("init",sourceObject(config.wasm.value))
        return block(runtime).also { caller.ensureActive() }
    } catch (failure: Throwable) {
        val mapped = if (failure is BrowserFailure) browserError(failure) else failure
        withContext(NonCancellable) {
            try { host?.let { result(jsCall(it, "close", emptyObject())) } }
            catch (cleanup: Throwable) { if (cleanup !== mapped) mapped.addSuppressed(cleanup) }
        }
        throw mapped
    }
}

suspend fun <T> withTinyAsr(config: BrowserTinyAsrConfig, block: suspend (TinyAsr) -> T): T =
    withOpenedTinyAsr(openTinyAsr(config), block)

/** Provisional browser catalog. The Wasm Blob is reusable across scoped
 * Workers; each model task opens only its selected ASR+VAD. Browser-specific
 * sources use explicit immutable Blob/File or transferred ArrayBuffer. */
data class BrowserModelSetConfig(
    val moduleUrl: String,
    val workerUrl: String,
    val wasm: BrowserBytes,
    val models: ModelSet,
    val source: BrowserByteSource? = null,
    val cacheNamespace: String,
    val cachePolicy: BrowserCachePolicy = BrowserCachePolicy.Prefer,
    val maxCacheBytes: Int = 256 * 1024 * 1024,
    val timeoutMs: Int = 120_000,
) {
    internal fun config(pack: ModelPack) = BrowserTinyAsrConfig(moduleUrl,workerUrl,wasm,pack,source,
        cacheNamespace,cachePolicy,maxCacheBytes,timeoutMs)
}

@JsFun("(lid,vad)=>({lid,vad})")
private external fun lidObject(lid: JsAny,vad: JsAny): JsAny
@JsFun("(handle,n,get,codes)=>{const pcm=new Float32Array(n);for(let i=0;i<n;i++)pcm[i]=get(i);return {handle,pcm,candidates:JSON.parse(codes)};}")
private external fun lidPcmObject(handle:Int,n:Int,get:(Int)->Float,codes:String):JsAny

private class BrowserDetector(val opening: BrowserOpening, val handle:Int, val classes:List<String>) {
    suspend fun detect(samples:FloatArray,candidates:List<String>):TransportLidResult {
        val names = JsonArray(candidates.map(::JsonPrimitive)).toString()
        val raw = response(opening.admit("detect",lidPcmObject(handle,samples.size,{samples[it]},names)))
        val rc=raw["rc"]?.jsonPrimitive?.intOrNull ?: throw AsrException.Protocol("invalid browser LID status")
        val code=raw["code"]?.jsonPrimitive?.contentOrNull ?: throw AsrException.Protocol("invalid browser LID code")
        val probability=raw["probability"]?.jsonPrimitive?.floatOrNull ?: throw AsrException.Protocol("invalid browser LID probability")
        return TransportDecoding().lid(rc,code,probability)
    }
}
private suspend fun <T> withDetector(config:BrowserTinyAsrConfig,lid:PackAsset,vad:PackAsset,block:suspend (BrowserDetector)->T):T =
    browserOpening(config) { runtime ->
        val l=runtime.asset(lid)
        val v=runtime.asset(vad)
        val opened=response(runtime.admit("openLid",lidObject(l,v)))
        val classes=opened["classes"]?.jsonArray?.map { it.jsonPrimitive.content }
            ?: throw AsrException.Protocol("missing browser LID classes")
        if(classes.isEmpty() || classes.size>4096 || classes.distinct().size!=classes.size)
            throw AsrException.Protocol("invalid browser LID classes")
        var primary:Throwable?=null
        try { block(BrowserDetector(runtime,opened.number("handle"),classes)) }
        catch(e:Throwable){primary=e;throw e}
        finally {
            // On failure browserOpening owns disposal (including constructor
            // errors). On successful completion close the detector Worker.
            if(primary==null) withContext(NonCancellable) { result(jsCall(runtime.host,"close",emptyObject())) }
        }
    }

suspend fun openTinyAsr(config:BrowserModelSetConfig):TinyAsr {
    if(!isBlob(config.wasm.value)) throw AsrException.InvalidInput("browser model set requires reusable Wasm Blob")
    if(config.models.sources.isNotEmpty())
        throw AsrException.Unsupported("browser model set requires explicit BrowserByteSource")
    val resolved=config.models.resolved
    // The common graph has already validated ownership, compatibility and
    // cycles, including optional paragraph role. ASR pack pulls it only when selected.
    val plain=resolved.map { p->
        ModelPack(p.revision,p.languages,p.assets.filter { it.role in setOf(ModelRole.ASR,ModelRole.VAD,ModelRole.PARAGRAPH) }).also { pack ->
            // Validate every declared language/role manifest before even
            // creating the detector host; actual model metadata stays lazy.
            ModelManifest(pack.revision,pack.languages,pack.assets.map { it.file() })
        }
    }
    val byLanguage=plain.flatMap { p->p.languages.map { it to p } }.toMap()
    val first=resolved.first()
    val lid=first.assets.single { it.role==ModelRole.LID }
    val vad=first.assets.single { it.role==ModelRole.VAD }
    resolved.forEach { p->p.assets.forEach { it.browserJson() } }
    val detectorConfig=config.config(plain.first())
    if(config.moduleUrl.isBlank() || config.workerUrl.isBlank() ||
        config.maxCacheBytes !in 1..(512*1024*1024) || config.timeoutMs !in 1..600_000 ||
        !Regex("[A-Za-z0-9_-]{1,64}").matches(config.cacheNamespace))
        throw AsrException.InvalidInput("invalid browser configuration")
    // Validate detector actual model and feature capability on open, without
    // loading any ASR pack. Only the selected task's ASR is opened lazily.
    val classes = withDetector(detectorConfig,lid,vad){ it.classes }
    val available=byLanguage.keys
    return CatalogTinyAsr(byLanguage, { pack->openTinyAsr(config.config(pack)) },
        auto={input, language, limit, selected ->
            try {
                // The detector worker is fully released before selected ASR
                // starts. The common bounded replay retains only original PCM.
                val plan = if(language.detection.candidates.any { it !in available }) null
                    else lidPlan(available.map { it.value }, true, classes, language.detection)
                if(plan==null) {
                    selected(resolveAuto(noSupportedCandidate(),language.fallback,available),input,null)
                } else withLidReplay(input,limit) { prefix,replay ->
                    val decision=withDetector(detectorConfig,lid,vad){ detector->
                        if(detector.classes!=classes) throw AsrException.ModelRevisionMismatch("browser LID classes changed")
                        classifyLid(plan,prefix,language.detection.minimumConfidence,detector::detect)
                    }
                    val choice=resolveAuto(decision,language.fallback,available)
                    selected(choice,if(choice.code==null)null else replay,null)
                }
            } catch(e:PcmFailure){throw pcmError(e)}
            catch(e:TransportFailure){throw transportError(e)}
        },
        detect={audio,options ->
            try {
                val plan=lidPlan(available.map{it.value},true,classes,options)
                if(plan==null) noSupportedCandidate()
                else withDetector(detectorConfig,lid,vad){ detector->
                    if(detector.classes!=classes) throw AsrException.ModelRevisionMismatch("browser LID classes changed")
                    classifyLid(plan,lidPrefix(sourceInput(audio)),options.minimumConfidence,detector::detect)
                }
            } catch(e:PcmFailure){throw pcmError(e)}
            catch(e:TransportFailure){throw transportError(e)}
        })
}
suspend fun <T> withTinyAsr(config:BrowserModelSetConfig,block:suspend(TinyAsr)->T):T =
    withOpenedTinyAsr(openTinyAsr(config),block)

private class BrowserTransport(
    private val host: JsAny, private val model: Int, private val metadata: TransportInfo,
) : RecognitionTransport {
    private val io = Mutex()
    private var dead = false

    override suspend fun info() = metadata

    suspend fun call(operation: TransportOperation, name: String, data: JsAny): JsAny = io.withLock {
        if (dead) throw TransportFailure(operation, TransportFailureKind.BACKEND, "browser worker terminated")
        try { result(jsCall(host, name, data)) }
        catch (e: BrowserFailure) {
            if (e.code in setOf("closed", "terminated", "worker", "trap", "timeout")) dead = true
            val kind = if (e.code == "unsupported") TransportFailureKind.UNSUPPORTED
                else if (e.code == "protocol") TransportFailureKind.PROTOCOL else TransportFailureKind.BACKEND
            throw TransportFailure(operation, kind, "browser worker " + e.code)
        }
    }

    override suspend fun create(request: TransportRequest): TransportSession {
        val context=request.context
        validateContext(context)
        val raw = call(TransportOperation.CREATE, "create", createObject(model,
            if (request.mode == TransportMode.LIVE) "live" else "file", request.language, request.beamWidth ?: 0,
            context?.title,context?.description,context?.caption,context?.score?:0f))
        val handle = try { response(raw).number("handle") }
        catch (_: BrowserFailure) { throw TransportFailure(TransportOperation.CREATE, TransportFailureKind.PROTOCOL, "invalid browser handle response") }
        return BrowserSession(this, handle, request.mode)
    }

    override suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult =
        throw TransportFailure(TransportOperation.DETECT_LANGUAGE, TransportFailureKind.UNSUPPORTED, "browser LID unavailable")

    suspend fun release(handle: Int) {
        io.withLock {
            if (dead) return
            try { result(jsCall(host, "release", handleObject(handle))) }
            catch (e: BrowserFailure) {
                if (e.code in setOf("closed", "terminated", "worker", "trap", "timeout")) { dead = true; return }
                throw TransportFailure(TransportOperation.CLOSE, TransportFailureKind.PROTOCOL, "browser release failed")
            }
        }
    }

    suspend fun dispose() = io.withLock {
        try { result(jsCall(host, "close", emptyObject())) }
        catch (e: BrowserFailure) { throw TransportFailure(TransportOperation.CLOSE, TransportFailureKind.PROTOCOL, "browser owner close failed") }
        finally { dead = true }
    }.let { Unit }
}

private class BrowserSession(
    private val owner: BrowserTransport,
    private val handle: Int,
    override val mode: TransportMode,
) : TransportSession {
    private val decoder = TransportDecoding()
    private var pending: TransportRead? = null
    private var finished = false
    private var released = false

    override suspend fun push(pcm: FloatArray) {
        val value = owner.call(TransportOperation.PUSH, "push", pcmObject(handle, pcm.size) { pcm[it] })
        if (mode == TransportMode.LIVE) pending = decoder.read(mode, packetValue(value), false, TransportOperation.PUSH)
        else if (packetValue(value) != null)
            throw TransportFailure(TransportOperation.PUSH, TransportFailureKind.PROTOCOL, "unexpected browser file push packet")
    }

    override suspend fun next(): TransportRead {
        if (mode == TransportMode.LIVE) {
            val packet = pending
            if (packet != null) { pending = null; return packet }
            return if (finished) TransportRead.Drained else TransportRead.AwaitingInput
        }
        val value = owner.call(TransportOperation.NEXT, "next", handleObject(handle))
        val packet = decoder.read(mode, packetValue(value), finished)
        if (drainedValue(value) != (packet == TransportRead.Drained))
            throw TransportFailure(TransportOperation.NEXT, TransportFailureKind.PROTOCOL, "browser drain state differs")
        return packet
    }

    override suspend fun finish() {
        val value = owner.call(TransportOperation.FINISH, "finish", handleObject(handle))
        if (mode == TransportMode.LIVE) pending = decoder.read(mode, packetValue(value), true, TransportOperation.FINISH)
        else if (packetValue(value) != null)
            throw TransportFailure(TransportOperation.FINISH, TransportFailureKind.PROTOCOL, "unexpected browser file finish packet")
        finished = true
    }

    override suspend fun close() {
        if (released) return
        released = true
        owner.release(handle)
    }
}
