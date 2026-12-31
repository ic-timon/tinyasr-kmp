@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.js.JsAny
import kotlin.js.Promise
import tinyasr.internal.transport.*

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
@JsFun("(asr,vad) => ({asr,vad})")
private external fun modelObject(asr: JsAny, vad: JsAny): JsAny
@JsFun("(model,mode,language,beam) => ({model,mode,language,beam})")
private external fun createObject(model: Int, mode: String, language: String, beam: Int): JsAny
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
 * Auto, LID, paragraph/context, multi-pack and common local filesystem
 * ModelStore are not silently emulated in this first browser slice. */
suspend fun openTinyAsr(config: BrowserTinyAsrConfig): TinyAsr {
    val pack = config.pack
    if (pack.dependencies.isNotEmpty() || pack.source != null ||
        pack.assets.map { it.role }.toSet() != setOf(ModelRole.ASR, ModelRole.VAD))
        throw AsrException.Unsupported("browser explicit ASR and VAD pack required")
    // Validate before launching a Worker or asking a host source.
    ModelManifest(pack.revision, pack.languages, pack.assets.map { it.file() })
    val assets = pack.assets.associateWith { it.browserJson() }
    if (pack.languages.isEmpty() || config.moduleUrl.isBlank() || config.workerUrl.isBlank() ||
        config.maxCacheBytes !in 1..(512 * 1024 * 1024) || config.timeoutMs !in 1..600_000 ||
        !Regex("[A-Za-z0-9_-]{1,64}").matches(config.cacheNamespace))
        throw AsrException.InvalidInput("invalid browser configuration")
    var host: JsAny? = null
    try {
        val caller = currentCoroutineContext()
        // Once admitted, a bounded browser operation must settle so its
        // owner can be released. Cancellation wins before any next admission,
        // including a failed cache probe that would otherwise call the host.
        suspend fun <T> admit(block: suspend () -> T): T {
            caller.ensureActive()
            try { return withContext(NonCancellable) { block() } }
            finally { caller.ensureActive() }
        }
        admit {
            host = result(jsHost(config.moduleUrl, config.workerUrl, config.cacheNamespace,
                config.cachePolicy.name.lowercase(), config.maxCacheBytes, config.timeoutMs))
        }
        val runtime = checkNotNull(host)
        admit { result(jsCall(runtime, "init", sourceObject(config.wasm.value))) }
        suspend fun asset(role: ModelRole): JsAny {
            val record = pack.assets.single { it.role == role }
            val json = assets.getValue(record)
            // First inspect cache; corrupt hits intentionally reject this
            // attempt instead of calling the source automatically.
            return try {
                admit { result(jsCall(runtime, "asset", assetObject(json, null))) }
            } catch (failure: BrowserFailure) {
                caller.ensureActive()
                if (failure.code != "missing" || config.source == null) throw failure
                val supplied = try { config.source.load(record) }
                catch (failure: CancellationException) { throw failure }
                catch (failure: AsrException) { throw failure }
                catch (_: Exception) { throw AsrException.ModelUnavailable("browser model source failed") }
                finally { caller.ensureActive() }
                admit { result(jsCall(runtime, "asset", assetObject(json, supplied.value))) }
            }
        }
        val asr = asset(ModelRole.ASR)
        val vad = asset(ModelRole.VAD)
        val opened = admit { result(jsCall(runtime, "open", modelObject(asr, vad))) }
        val data = response(opened)
        val codes = data["languages"]?.jsonArray?.map { it.jsonPrimitive.content }
            ?: throw BrowserFailure("worker", "missing browser model languages")
        if (codes.isEmpty() || codes.distinct().size != codes.size || codes.map(::LanguageCode).toSet() != pack.languages.toSet())
            throw AsrException.ModelRevisionMismatch("actual browser model languages differ from pack")
        val chunkMs = data.number("chunkMs")
        if (chunkMs !in 1..4096) throw BrowserFailure("worker", "invalid browser model chunk")
        val info = TransportInfo(10, codes, codes.associateWith { chunkMs * 16 }, 65536, false)
        val transport = BrowserTransport(runtime, data.number("handle"), info)
        return LocalTinyAsr(PlatformModel(transport, transport::dispose), info, supportsContext = false)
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
        if (request.context != null)
            throw TransportFailure(TransportOperation.CREATE, TransportFailureKind.UNSUPPORTED, "browser context unavailable")
        val raw = call(TransportOperation.CREATE, "create", createObject(model,
            if (request.mode == TransportMode.LIVE) "live" else "file", request.language, request.beamWidth ?: 0))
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
