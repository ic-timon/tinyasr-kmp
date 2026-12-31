@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.ictimon.tinyasr.internal.nativebridge

import cnames.structs.TinylidModel
import cnames.structs.tinyasr_file
import cnames.structs.tinyasr_models
import cnames.structs.tinyasr_session
import kotlinx.cinterop.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime
import platform.posix.timespec
import platform.posix.strnlen
import io.github.ictimon.tinyasr.MAX_CONTEXT_BYTES
import io.github.ictimon.tinyasr.internal.capi.*
import io.github.ictimon.tinyasr.internal.transport.*

/** Same provisional internal boundary ceilings as the JNI transport. */
private const val MAX_PATH = 4096
private const val MAX_CODE = 128
private const val MAX_CANDIDATES = 4096
private const val MAX_PUSH = 16_000
private const val MAX_LID_FRAMES = 480_000
private const val MAX_PACKET = 4 * 1024 * 1024
private const val MAX_MODEL_BYTES = 32 * 1024 * 1024
private const val MAX_CHILDREN = 4096
private const val MAX_BEAM = 64

private fun invalid(op: TransportOperation, message: String): Nothing =
    throw TransportFailure(op, TransportFailureKind.INVALID_REQUEST, message)
private fun backend(op: TransportOperation, message: String): Nothing =
    throw TransportFailure(op, TransportFailureKind.BACKEND, message)
private fun protocol(op: TransportOperation, message: String): Nothing =
    throw TransportFailure(op, TransportFailureKind.PROTOCOL, message)
private fun limit(op: TransportOperation, message: String): Nothing =
    throw TransportFailure(op, TransportFailureKind.RESOURCE_LIMIT, message)

/** Native C input is strict UTF-8 terminated in a temporary arena. No
 * replacement of unpaired surrogates and no accidental embedded C NUL.
 */
internal fun nativeUtf8Input(text: String, op: TransportOperation, maxBytes: Int, allowEmpty: Boolean = false): ByteArray {
    if (maxBytes < 0 || maxBytes == Int.MAX_VALUE) invalid(op, "invalid text limit")
    if ('\u0000' in text) invalid(op, "embedded NUL in input")
    // Bound source length before allocating its UTF-8 encoding.
    if (text.length > maxBytes || (!allowEmpty && text.isEmpty())) invalid(op, "invalid text input length")
    val bytes = try { text.encodeToByteArray(throwOnInvalidSequence = true) }
    catch (_: CharacterCodingException) { invalid(op, "invalid Unicode input") }
    if (bytes.size > maxBytes) invalid(op, "text input exceeds byte limit")
    return bytes
}
private fun MemScope.cInput(text: String, op: TransportOperation, maxBytes: Int, allowEmpty: Boolean = false): CPointer<ByteVar> {
    val bytes = nativeUtf8Input(text, op, maxBytes, allowEmpty)
    val buffer = allocArray<ByteVar>(bytes.size + 1)
    for (i in bytes.indices) buffer[i] = bytes[i]
    buffer[bytes.size] = 0
    return buffer
}

/** Borrowed C string is valid only until the next native operation. Copy
 * exactly the bounded NUL-terminated bytes and strictly decode immediately
 * under the owning object's lock. Never use replacing toKString().
 */
internal fun ownedNativeText(pointer: CPointer<ByteVar>?, op: TransportOperation, maxBytes: Int): String? {
    if (maxBytes < 0 || maxBytes == Int.MAX_VALUE) invalid(op, "invalid text limit")
    if (pointer == null) return null
    val length = strnlen(pointer, (maxBytes + 1).convert())
    if (length > maxBytes.toULong()) limit(op, "native text exceeds byte limit")
    val copy = pointer.readBytes(length.toInt())
    return try { copy.decodeToString(throwOnInvalidSequence = true) }
    catch (_: CharacterCodingException) { protocol(op, "invalid native UTF-8") }
}

// Match JNI's raw boundary syntax; actual model availability still
// comes from exact native metadata, not from these ASCII characters.
private fun validCode(code: String): Boolean = code.isNotEmpty() && code.length <= MAX_CODE &&
    code.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

private fun ownedPcm(pcm: FloatArray, op: TransportOperation, cap: Int): FloatArray {
    if (pcm.isEmpty() || pcm.size > cap) invalid(op, "invalid PCM count")
    val snapshot = pcm.copyOf()
    if (snapshot.any { !it.isFinite() || it !in -1f..1f }) invalid(op, "PCM must be finite and within [-1,1]")
    return snapshot
}
private fun ownedModelBytes(bytes: ByteArray, op: TransportOperation): ByteArray {
    if (bytes.isEmpty() || bytes.size > MAX_MODEL_BYTES) invalid(op, "invalid model byte length")
    return bytes.copyOf()
}
private fun monotonicSeconds(): Double = memScoped {
    val t = alloc<timespec>()
    if (clock_gettime(CLOCK_MONOTONIC.toUInt(), t.ptr) != 0) 0.0
    else t.tv_sec.toDouble() + t.tv_nsec.toDouble() * 1e-9
}

// Typed handles are private; a caller cannot construct or reinterpret a raw
// pointer via the transport. Only child destructor releases its pointer.
private sealed interface ChildHandle {
    class File(val pointer: CPointer<tinyasr_file>) : ChildHandle
    class Live(val pointer: CPointer<tinyasr_session>) : ChildHandle
}
private fun freeChild(child: ChildHandle) = when (child) {
    is ChildHandle.File -> tinyasr_file_free(child.pointer)
    is ChildHandle.Live -> tinyasr_session_free(child.pointer)
}

/** macOS ARM64 actual static C interop behind shared RecognitionTransport.
 * Explicit local model inputs only; no registry/provider/cache selection.
 * Model gate protects close/create/info/LID and child lifetime. Sessions
 * use independent gates; no global inference mutex. Native methods are
 * synchronous on the caller thread. SessionOwner supplies structured
 * admission/cancellation for actual recognition tasks.
 */
internal class NativeTransport private constructor(
    private var model: CPointer<tinyasr_models>?,
    private var lid: CPointer<TinylidModel>?,
    private val languages: List<String>,
    private val chunkFrames: Int,
) : RecognitionTransport {
    private val gate = Mutex()
    private var children = 0
    private val decoding = TransportDecoding()

    private fun modelFor(op: TransportOperation): CPointer<tinyasr_models> = model ?: invalid(op, "model closed")

    override suspend fun info(): TransportInfo = gate.withLock {
        modelFor(TransportOperation.INFO)
        TransportInfo(tinyasr_version().toInt(), languages.toList(), languages.associateWith { chunkFrames }, MAX_PUSH, lid != null)
    }

    override suspend fun create(request: TransportRequest): TransportSession = gate.withLock {
        val op = TransportOperation.CREATE
        val m = modelFor(op)
        if (children == MAX_CHILDREN) limit(op, "native child handle limit reached")
        if (!validCode(request.language) || request.language !in languages) invalid(op, "language not available in model")
        val beam = request.beamWidth ?: 0
        if (beam < 0 || beam > MAX_BEAM) invalid(op, "invalid beam width")
        val handle: ChildHandle = memScoped {
            val code = cInput(request.language, op, MAX_CODE)
            val err = allocArray<ByteVar>(512)
            err[0] = 0
            val context = request.context
            val score = context?.score ?: 0f
            if (!score.isFinite()) invalid(op, "invalid context score")
            val title = context?.title?.let { cInput(it, op, MAX_CONTEXT_BYTES, true) }
            val description = context?.description?.let { cInput(it, op, MAX_CONTEXT_BYTES, true) }
            val caption = context?.caption?.let { cInput(it, op, MAX_CONTEXT_BYTES, true) }
            when (request.mode) {
                TransportMode.FILE -> {
                    val pointer = tinyasr_file_new(m, code, beam.toUInt(), err, 512uL) ?: backend(op, "native file create failed")
                    try { tinyasr_file_set_context(pointer, title, description, caption, score); ChildHandle.File(pointer) } catch (failure: Throwable) { tinyasr_file_free(pointer); throw failure }
                }
                TransportMode.LIVE -> {
                    val pointer = tinyasr_session_new(m, code, staticCFunction(::monotonicSeconds), beam.toUInt(), 0, err, 512uL)
                        ?: backend(op, "native live create failed")
                    try { tinyasr_session_set_context(pointer, title, description, caption, score); ChildHandle.Live(pointer) } catch (failure: Throwable) { tinyasr_session_free(pointer); throw failure }
                }
            }
        }
        try {
            val session = NativeSession(request.mode, handle, ::releaseChild)
            children++
            session
        } catch (failure: Throwable) {
            freeChild(handle)
            throw failure
        }
    }

    // Keep model child count admitted until *after* native child destructor.
    private suspend fun releaseChild(child: ChildHandle) = gate.withLock {
        check(children > 0 && model != null)
        freeChild(child)
        children--
    }

    override suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult = gate.withLock {
        val op = TransportOperation.DETECT_LANGUAGE
        modelFor(op)
        val l = lid ?: throw TransportFailure(op, TransportFailureKind.UNSUPPORTED, "LID model unavailable")
        if (candidates.any { !validCode(it) }) invalid(op, "invalid candidate code")
        // Bound aggregate candidates without allocating an unbounded joined string.
        var count = 0
        for (candidate in candidates) {
            val length = candidate.length // validated ASCII code
            if (length > MAX_CANDIDATES - count || (count > 0 && length == MAX_CANDIDATES - count)) invalid(op, "candidate list exceeds byte limit")
            count += length + if (count > 0) 1 else 0
        }
        val copy = ownedPcm(pcm, op, MAX_LID_FRAMES)
        memScoped {
            val codes = cInput(candidates.joinToString(","), op, MAX_CANDIDATES, allowEmpty = true)
            val code = allocArray<ByteVar>(MAX_CODE + 1)
            code[0] = 0
            val probability = alloc<FloatVar>()
            probability.value = Float.NaN
            val rc = copy.usePinned { tinylid_detect(l, it.addressOf(0), copy.size.toULong(), codes, code, (MAX_CODE + 1).toULong(), probability.ptr) }
            val language = ownedNativeText(code, op, MAX_CODE) ?: protocol(op, "missing LID code")
            decoding.lid(rc, language, probability.value)
        }
    }

    /** Busy raw model close fails without partially releasing either model.
     * Normal SessionOwner disposal waits for all registered child releases.
     */
    suspend fun close() = withContext(NonCancellable) {
        gate.withLock {
            if (children != 0) invalid(TransportOperation.CLOSE, "model has active children")
            model?.let { tinyasr_free(it); model = null }
            lid?.let { tinylid_free(it); lid = null }
        }
    }

    companion object {
        fun open(
            asrPath: String,
            vadPath: String,
            paragraphPath: String? = null,
            lidModel: ByteArray? = null,
            lidVad: ByteArray? = null,
        ): NativeTransport {
            val op = TransportOperation.CREATE
            if (tinyasr_version() != 10u) throw TransportFailure(op, TransportFailureKind.UNSUPPORTED, "unsupported native ABI")
            if ((lidModel == null) != (lidVad == null)) invalid(op, "LID model and VAD required together")
            var model: CPointer<tinyasr_models>? = null
            var lid: CPointer<TinylidModel>? = null
            try {
                memScoped {
                    val a = cInput(asrPath, op, MAX_PATH)
                    val v = cInput(vadPath, op, MAX_PATH)
                    val para = paragraphPath?.let { cInput(it, op, MAX_PATH) }
                    val err = allocArray<ByteVar>(512); err[0] = 0
                    val m = tinyasr_load_file(a, v, err, 512uL) ?: backend(op, "native model load failed")
                    model = m // record ownership before subsequent fallible calls
                    if (para != null && tinyasr_set_para_file(m, para, err, 512uL) != 1) backend(op, "native paragraph model load failed")
                }
                if (lidModel != null && lidVad != null) {
                    val m = ownedModelBytes(lidModel, op); val v = ownedModelBytes(lidVad, op)
                    val l = m.usePinned { tinylid_load(it.addressOf(0).reinterpret(), m.size.toULong()) }
                        ?: backend(op, "native LID model load failed")
                    lid = l
                    if (v.usePinned { tinylid_set_vad(l, it.addressOf(0).reinterpret(), v.size.toULong()) } != 0) backend(op, "native LID VAD load failed")
                }
                val m = checkNotNull(model)
                val n = tinyasr_lang_count(m)
                if (n == 0u || n > 4096u) protocol(op, "invalid native language count")
                val languages = List(n.toInt()) { i -> ownedNativeText(tinyasr_lang(m, i.toUInt()), op, MAX_CODE) ?: protocol(op, "missing native language code") }
                val hint = tinyasr_chunk_ms(m)
                if (hint == 0u || hint > (Int.MAX_VALUE / 16).toUInt()) protocol(op, "invalid native chunk hint")
                return NativeTransport(m, lid, languages, hint.toInt() * 16)
            } catch (failure: Throwable) {
                lid?.let { tinylid_free(it) }
                model?.let { tinyasr_free(it) }
                throw failure
            }
        }
    }
}

/** Private actual native adapter; only one retained owned live packet.
 * Shared TransportDecoding and existing common lifecycle own protocol,
 * canonical scheduling and task semantics (not duplicated in this layer).
 */
private class NativeSession(
    override val mode: TransportMode,
    private var handle: ChildHandle?,
    private val release: suspend (ChildHandle) -> Unit,
) : TransportSession {
    private val gate = Mutex()
    private val decoding = TransportDecoding()
    private var pending: TransportRead? = null
    private var waiting = true
    private var finished = false
    private var drained = false
    private var failed = false

    private suspend inline fun <T> operation(op: TransportOperation, block: (ChildHandle) -> T): T = gate.withLock {
        val child = handle ?: invalid(op, "native session closed")
        if (failed) invalid(op, "native session failed")
        try { block(child) } catch (failure: Throwable) { failed = true; throw failure }
    }
    private fun requireWritable(op: TransportOperation) {
        if (finished || !waiting || pending != null) invalid(op, "finish or drain already pending")
    }
    private fun read(pointer: CPointer<ByteVar>?, op: TransportOperation): TransportRead =
        decoding.read(mode, ownedNativeText(pointer, op, MAX_PACKET), finished, op)

    override suspend fun push(pcm: FloatArray) = operation(TransportOperation.PUSH) { child ->
        val op = TransportOperation.PUSH
        requireWritable(op)
        val copy = ownedPcm(pcm, op, MAX_PUSH)
        when (child) {
            is ChildHandle.File -> copy.usePinned { tinyasr_file_push(child.pointer, it.addressOf(0), copy.size.toULong()) }
            is ChildHandle.Live -> pending = copy.usePinned { read(tinyasr_session_push(child.pointer, it.addressOf(0), copy.size.toULong()), op) }
        }
        waiting = false
    }
    override suspend fun next(): TransportRead = operation(TransportOperation.NEXT) { child ->
        when (child) {
            is ChildHandle.Live -> pending?.let { pending = null; it } ?: if (finished) TransportRead.Drained else { waiting = true; TransportRead.AwaitingInput }
            is ChildHandle.File -> if (drained) TransportRead.Drained else read(tinyasr_file_next(child.pointer), TransportOperation.NEXT).also {
                if (it == TransportRead.AwaitingInput) waiting = true
                if (it == TransportRead.Drained) drained = true
            }
        }
    }
    override suspend fun finish() = operation(TransportOperation.FINISH) { child ->
        requireWritable(TransportOperation.FINISH)
        finished = true
        when (child) {
            is ChildHandle.File -> tinyasr_file_finish(child.pointer)
            is ChildHandle.Live -> pending = read(tinyasr_session_finish(child.pointer), TransportOperation.FINISH)
        }
    }
    override suspend fun close() = withContext(NonCancellable) {
        gate.withLock {
            val child = handle ?: return@withLock
            release(child)
            handle = null
            pending = null
        }
    }
}
