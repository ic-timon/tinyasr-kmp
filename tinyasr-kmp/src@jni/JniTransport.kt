package io.github.ictimon.tinyasr.internal.jni

import java.io.IOException
import java.nio.charset.CharacterCodingException
import io.github.ictimon.tinyasr.internal.transport.*

/** Standard UTF-8 bytes, never JNI modified UTF-8. NUL isn't a valid C
 * string input; unpaired UTF-16 surrogates must not silently be replaced.
 */
internal fun utf8Input(text: String, operation: TransportOperation): ByteArray {
    if ('\u0000' in text) throw TransportFailure(operation, TransportFailureKind.INVALID_REQUEST, "embedded NUL in input")
    return try { text.encodeToByteArray(throwOnInvalidSequence = true) }
    catch (_: CharacterCodingException) { throw TransportFailure(operation, TransportFailureKind.INVALID_REQUEST, "invalid Unicode input") }
}
internal fun utf8Output(bytes: ByteArray, operation: TransportOperation): String =
    try { bytes.decodeToString(throwOnInvalidSequence = true) }
    catch (_: CharacterCodingException) { throw TransportFailure(operation, TransportFailureKind.PROTOCOL, "invalid native UTF-8") }

private inline fun <T> bridgeCall(operation: TransportOperation, call: () -> T): T = try {
    call()
} catch (e: NativeProtocolException) {
    throw TransportFailure(operation, TransportFailureKind.PROTOCOL, e.message ?: "native protocol failure")
} catch (e: NativeLimitException) {
    throw TransportFailure(operation, TransportFailureKind.RESOURCE_LIMIT, e.message ?: "native budget exceeded")
} catch (e: IOException) {
    throw TransportFailure(operation, TransportFailureKind.BACKEND, e.message ?: "native operation failed")
} catch (e: IllegalArgumentException) {
    throw TransportFailure(operation, TransportFailureKind.INVALID_REQUEST, e.message ?: "invalid native arguments")
} catch (e: IllegalStateException) {
    throw TransportFailure(operation, TransportFailureKind.INVALID_REQUEST, e.message ?: "invalid native state")
} catch (_: UnsatisfiedLinkError) {
    throw TransportFailure(operation, TransportFailureKind.UNSUPPORTED, "JNI bridge not loaded or incompatible")
}

/** One explicitly supplied local ASR model, optionally a local LID model.
 * Not the final model registry/cache/provider: the policy for choosing,
 * resolving and verifying packs lives above this thin transport. Native
 * operations are synchronous on the caller's thread. SessionOwner and
 * ManagedSession provide the accepted structured lifetime/cancellation
 * semantics; close this transport in the owner's disposal callback.
 */
internal class JniTransport private constructor(
    private var model: Long,
    private var lid: Long,
) : RecognitionTransport {
    private val gate = Any()
    private val decoding = TransportDecoding()

    private fun modelHandle(operation: TransportOperation): Long =
        model.takeIf { it != 0L } ?: throw TransportFailure(operation, TransportFailureKind.INVALID_REQUEST, "model closed")

    override suspend fun info(): TransportInfo = synchronized(gate) {
        bridgeCall(TransportOperation.INFO) {
            val h = modelHandle(TransportOperation.INFO)
            val languages = List(JniBindings.modelLangCount(h)) {
                utf8Output(JniBindings.modelLang(h, it), TransportOperation.INFO)
            }
            val hint = JniBindings.modelChunkMs(h) * 16
            TransportInfo(JniBindings.version(), languages, languages.associateWith { hint }, JniBindings.MAX_PUSH_FRAMES, lid != 0L)
        }
    }

    override suspend fun create(request: TransportRequest): TransportSession = synchronized(gate) {
        bridgeCall(TransportOperation.CREATE) {
            val h = modelHandle(TransportOperation.CREATE)
            val context = request.context
            val id = JniBindings.createSession(h, request.mode.nativeKind(), utf8Input(request.language, TransportOperation.CREATE),
                request.beamWidth ?: 0, context?.title?.let { utf8Input(it, TransportOperation.CREATE) },
                context?.description?.let { utf8Input(it, TransportOperation.CREATE) },
                context?.caption?.let { utf8Input(it, TransportOperation.CREATE) }, context?.score ?: 0f)
            try { JniSession(request.mode, id) }
            catch (failure: Throwable) {
                runCatching { JniBindings.closeHandle(id, request.mode.nativeKind()) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }

    override suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult = synchronized(gate) {
        bridgeCall(TransportOperation.DETECT_LANGUAGE) {
            modelHandle(TransportOperation.DETECT_LANGUAGE)
            if (lid == 0L) throw TransportFailure(TransportOperation.DETECT_LANGUAGE, TransportFailureKind.UNSUPPORTED, "LID model unavailable")
            if (candidates.any { it.isBlank() || it.any { c -> c == ',' || c.isWhitespace() } })
                throw TransportFailure(TransportOperation.DETECT_LANGUAGE, TransportFailureKind.INVALID_REQUEST, "invalid candidate code")
            val probability = floatArrayOf(Float.NaN)
            val code = JniBindings.detect(lid, pcm, 0, pcm.size, utf8Input(candidates.joinToString(","), TransportOperation.DETECT_LANGUAGE), probability)
            if (code == null) decoding.lid(0, "", probability[0])
            else decoding.lid(1, utf8Output(code, TransportOperation.DETECT_LANGUAGE), probability[0])
        }
    }

    /** Idempotent after a successful release. Native registry rejects model
     * close while any child still exists; no partial model free on busy.
     */
    fun close() = synchronized(gate) {
        bridgeCall(TransportOperation.CLOSE) {
            if (model != 0L) { JniBindings.closeHandle(model, JniBindings.MODEL); model = 0L }
            if (lid != 0L) { JniBindings.closeHandle(lid, JniBindings.LID); lid = 0L }
        }
    }

    companion object {
        fun open(
            asrPath: String,
            vadPath: String,
            paragraphPath: String? = null,
            lidModel: ByteArray? = null,
            lidVad: ByteArray? = null,
        ): JniTransport = bridgeCall(TransportOperation.CREATE) {
            if (JniBindings.version() != 10) throw TransportFailure(TransportOperation.CREATE, TransportFailureKind.UNSUPPORTED, "unsupported native ABI")
            if ((lidModel == null) != (lidVad == null)) throw TransportFailure(TransportOperation.CREATE, TransportFailureKind.INVALID_REQUEST, "LID model and VAD required together")
            val model = JniBindings.openModel(utf8Input(asrPath, TransportOperation.CREATE), utf8Input(vadPath, TransportOperation.CREATE), paragraphPath?.let { utf8Input(it, TransportOperation.CREATE) })
            var lid = 0L
            try {
                if (lidModel != null && lidVad != null) lid = JniBindings.openLid(lidModel, lidVad)
                JniTransport(model, lid)
            } catch (failure: Throwable) {
                if (lid != 0L) runCatching { JniBindings.closeHandle(lid, JniBindings.LID) }.exceptionOrNull()?.let(failure::addSuppressed)
                runCatching { JniBindings.closeHandle(model, JniBindings.MODEL) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }
}

private fun TransportMode.nativeKind(): Int = if (this == TransportMode.FILE) JniBindings.FILE else JniBindings.LIVE

/** Adapts one live returned packet or file next() into the shared typed
 * transport decoder. No text assembly, language selection, model cache,
 * PCM canonical scheduling or semantic completion logic is implemented here.
 */
private class JniSession(override val mode: TransportMode, private var handle: Long) : TransportSession {
    private val gate = Any()
    private var pending: TransportRead? = null
    private var waiting = true
    private var finished = false
    private var failed = false
    private val decoding = TransportDecoding()

    private fun read(bytes: ByteArray?, operation: TransportOperation): TransportRead =
        decoding.read(mode, bytes?.let { utf8Output(it, operation) }, finished, operation)

    private inline fun <T> operation(op: TransportOperation, block: () -> T): T = synchronized(gate) {
        if (handle == 0L || failed) throw TransportFailure(op, TransportFailureKind.INVALID_REQUEST, "closed or failed native session")
        try { bridgeCall(op, block) }
        catch (failure: Throwable) { failed = true; throw failure }
    }
    private fun requireWritable(op: TransportOperation) {
        if (finished || !waiting || pending != null)
            throw TransportFailure(op, TransportFailureKind.INVALID_REQUEST, "finish or drain already pending")
    }

    override suspend fun push(pcm: FloatArray) = operation(TransportOperation.PUSH) {
        requireWritable(TransportOperation.PUSH)
        val bytes = JniBindings.push(handle, mode.nativeKind(), pcm, 0, pcm.size)
        waiting = false
        if (mode == TransportMode.LIVE) pending = read(bytes, TransportOperation.PUSH)
        else if (bytes != null) throw TransportFailure(TransportOperation.PUSH, TransportFailureKind.PROTOCOL, "unexpected file push payload")
    }
    override suspend fun next(): TransportRead = operation(TransportOperation.NEXT) {
        if (mode == TransportMode.LIVE) {
            pending?.let { pending = null; it } ?: if (finished) TransportRead.Drained else {
                waiting = true; TransportRead.AwaitingInput
            }
        } else {
            read(JniBindings.fileNext(handle), TransportOperation.NEXT).also {
                if (it == TransportRead.AwaitingInput) waiting = true
            }
        }
    }
    override suspend fun finish() = operation(TransportOperation.FINISH) {
        requireWritable(TransportOperation.FINISH)
        val bytes = JniBindings.finish(handle, mode.nativeKind())
        finished = true
        if (mode == TransportMode.LIVE) pending = read(bytes, TransportOperation.FINISH)
        else if (bytes != null) throw TransportFailure(TransportOperation.FINISH, TransportFailureKind.PROTOCOL, "unexpected file finish payload")
    }
    override suspend fun close() = synchronized(gate) {
        if (handle != 0L) bridgeCall(TransportOperation.CLOSE) {
            JniBindings.closeHandle(handle, mode.nativeKind()); handle = 0L; pending = null
        }
    }
}
