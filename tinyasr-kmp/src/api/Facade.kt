package io.github.ictimon.tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.ProducerScope
import io.github.ictimon.tinyasr.internal.events.*
import io.github.ictimon.tinyasr.internal.lifecycle.*
import io.github.ictimon.tinyasr.internal.pcm.PcmInput
import io.github.ictimon.tinyasr.internal.pcm.PcmFailure
import io.github.ictimon.tinyasr.internal.pcm.PcmFailureKind
import io.github.ictimon.tinyasr.internal.pcm.ingestPcm
import io.github.ictimon.tinyasr.internal.transport.*

internal class Source private constructor(internal val input: PcmInput) : PcmSource {
    override val format = PcmFormat()
    override val replayable get() = input.replayable
    override val chunks: Flow<PcmChunk> get() = flow {
        try { input.claim().collect { emit(PcmChunk.wrap(it)) } }
        catch (e: PcmFailure) { throw pcmError(e) }
    }
    companion object {
        fun fromSamples(samples: FloatArray): Source = try { Source(PcmInput.fromSamples(samples)) }
            catch (e: PcmFailure) { throw pcmError(e) }
        fun singleUse(chunks: Flow<PcmChunk>) = Source(PcmInput.singleUse(chunks = chunks.map { it.snapshot }))
        fun replayable(chunks: () -> Flow<PcmChunk>) = Source(PcmInput.replayable { chunks().map { it.snapshot } })
        internal fun wrap(input: PcmInput) = Source(input)
    }
}
internal fun pcmError(e: PcmFailure): AsrException =
    if (e.kind == PcmFailureKind.CONSUMED) AsrException.InputConsumed()
    else AsrException.InvalidInput(e.message ?: "invalid PCM")

internal data class LocalRoles(val asr: String, val vad: String, val paragraph: String?, val lid: String? = null)
internal class PlatformModel(val transport: RecognitionTransport, val dispose: suspend () -> Unit, val lidClasses: List<String> = emptyList())
internal expect fun openLocalModel(roles: LocalRoles): PlatformModel

private fun roles(config: TinyAsrConfig): LocalRoles {
    if (config.modelCacheBytes != null) throw AsrException.Unsupported("model cache policy is not implemented")
    val values = config.models.toList()
    if (values.any { it.id !in setOf("asr", "vad", "paragraph", "lid") } ||
        values.map { it.id }.distinct().size != values.size)
        throw AsrException.ModelUnavailable("unknown or duplicate local model role")
    val paths = values.associate { it.id to it.location }
    if (paths.values.any { it.isBlank() || '\u0000' in it || "://" in it })
        throw AsrException.ModelUnavailable("explicit local model paths required")
    return LocalRoles(paths["asr"] ?: throw AsrException.ModelUnavailable("asr role required"),
        paths["vad"] ?: throw AsrException.ModelUnavailable("vad role required"), paths["paragraph"], paths["lid"])
}

internal fun transportError(e: TransportFailure): AsrException = when (e.kind) {
    TransportFailureKind.UNSUPPORTED -> AsrException.Unsupported(e.message ?: "unsupported backend")
    TransportFailureKind.INVALID_REQUEST -> AsrException.InvalidInput(e.message ?: "invalid request")
    TransportFailureKind.PROTOCOL, TransportFailureKind.RESOURCE_LIMIT -> AsrException.Protocol(e.message ?: "native protocol failure")
    TransportFailureKind.BACKEND -> AsrException.Protocol("native operation failed")
}

suspend fun openTinyAsr(config: TinyAsrConfig): TinyAsr {
    val local = roles(config)
    var model: PlatformModel? = null
    try {
        currentCoroutineContext().ensureActive()
        val info = withContext(NonCancellable) {
            val opened = openLocalModel(local)
            model = opened
            opened.transport.info().also {
                if (it.supportsLid != opened.lidClasses.isNotEmpty())
                    throw AsrException.Protocol("LID capability metadata differs")
            }
        }
        currentCoroutineContext().ensureActive()
        return LocalTinyAsr(checkNotNull(model), info)
    } catch (failure: Throwable) {
        val result = if (failure is TransportFailure) {
            if (failure.kind == TransportFailureKind.UNSUPPORTED) transportError(failure)
            else AsrException.ModelUnavailable("local model could not be opened")
        } else failure
        withContext(NonCancellable) {
            try { model?.dispose?.invoke() }
            catch (cleanup: Throwable) { if (cleanup !== result) result.addSuppressed(cleanup) }
        }
        throw result
    }
}

suspend fun <T> withTinyAsr(config: TinyAsrConfig, block: suspend (TinyAsr) -> T): T =
    withOpenedTinyAsr(openTinyAsr(config), block)

internal suspend fun <T> withOpenedTinyAsr(asr: TinyAsr, block: suspend (TinyAsr) -> T): T {
    var failure: Throwable? = null
    try { return block(asr) }
    catch (e: Throwable) { failure = e; throw e }
    finally {
        try { asr.close() } catch (e: Throwable) {
            val original = failure
            if (original == null) throw e
            if (original !== e) original.addSuppressed(e)
        }
    }
}

private fun TimedUnit.publicUnit() = TimedText(text, start, end, joinPrevious)
private fun render(units: List<TimedText>): String = buildString {
    for ((i, unit) in units.withIndex()) {
        if (i != 0 && !unit.joinPrevious) append(' ')
        append(unit.text)
    }
}
// Lazy view over immutable history, not eager copies of each previous snapshot.
private class PublicUnits(private val history: UnitHistory) : AbstractList<TimedText>() {
    override val size get() = history.size
    override fun get(index: Int) = history[index].publicUnit()
    override fun iterator(): Iterator<TimedText> = history.asSequence().map { it.publicUnit() }.iterator()
}

internal class PublicUpdate(
    private val snapshot: RecognitionSnapshot,
    override val language: LanguageCode?,
    override val languageDetection: LanguageDetection? = null,
) : RecognitionUpdate {
    override val revision get() = snapshot.revision
    override val confirmed: List<TimedText> = PublicUnits(snapshot.confirmed)
    override val draft: List<TimedText> = PublicUnits(snapshot.draft)
    override val text get() = snapshot.text
    override val endOfUtterances = snapshot.endOfUtterances.map { EndOfUtterance(it.at, it.probability) }
    override val completion = snapshot.completion?.let { if (it == RecognitionCompletion.SPEECH) Completion.SPEECH else Completion.NO_SPEECH }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class LocalTinyAsr(model: PlatformModel, private val info: TransportInfo, private val supportsContext: Boolean = true) : TinyAsr {
    private val transport = model.transport
    private val lidClasses = model.lidClasses.toList()
    private val owner = SessionOwner(transport, model.dispose)
    private val closed = MutableStateFlow(false)
    override val capabilities = AsrCapabilities(info.languages.map(::LanguageCode).toSet(), true, info.supportsLid, info.abiVersion)
    private fun active() { if (closed.value) throw AsrException.Closed() }
    private fun exact(language: Language): LanguageCode {
        active()
        val code = (language as? Language.Exact)?.code ?: throw AsrException.Unsupported("Auto language detection is not implemented")
        if (code.value !in info.languages) throw AsrException.Unsupported("language not present in local model")
        return code
    }
    private suspend fun ingest(input: PcmInput, code: LanguageCode, mode: TransportMode, beamWidth: Int?, context: RecognitionContext?, packet: suspend (TransportRead) -> Unit) {
        try { ingestPcm(owner, TransportRequest(mode, code.value, beamWidth, context), info, input, packet) }
        catch (e: PcmFailure) { throw pcmError(e) }
        catch (e: LifecycleViolation) { if (closed.value || e.message == "owner closing") throw AsrException.Closed() else throw AsrException.Protocol("invalid scoped lifecycle") }
        catch (e: TransportFailure) { throw transportError(e) }
    }

    /** Shared by single-pack and explicit catalog selection. Catalog outer
     * lease owns source lifetime; this instance owns admitted LID calls. */
    internal suspend fun <T> autoInput(
        input: PcmInput, language: Language.Auto, available: Set<LanguageCode>,
        prefixLimit: Int,
        block: suspend (TaskLanguage, PcmInput?) -> T,
    ): T {
        active()
        if (!info.supportsLid) throw AsrException.Unsupported("LID model unavailable")
        checkFallback(language, available)
        val options = language.detection
        val plan = if (options.candidates.any { it !in available }) null
            else lidPlan(available.map { it.value }, info.supportsLid, lidClasses, options)
        if (plan == null)
            return block(resolveAuto(noSupportedCandidate(), language.fallback, available), input)
        return try {
            withLidReplay(input, prefixLimit) { prefix, replay ->
                val decision = owner.withCollection {
                    classifyLid(transport, plan, prefix, options.minimumConfidence)
                }
                val selected = resolveAuto(decision, language.fallback, available)
                block(selected, if (selected.code == null) null else replay)
            }
        } catch (e: PcmFailure) { throw pcmError(e) }
        catch (e: LifecycleViolation) {
            if (closed.value || e.message == "owner closing") throw AsrException.Closed()
            throw AsrException.Protocol("invalid scoped lifecycle")
        }
        catch (e: TransportFailure) { throw transportError(e) }
    }

    private suspend fun <T> taskInput(
        audio: AudioInput, language: Language, prefixLimit: Int, block: suspend (TaskLanguage, PcmInput?) -> T,
    ): T = when (language) {
        is Language.Exact -> block(TaskLanguage(exact(language)), sourceInput(audio))
        is Language.Auto -> autoInput(sourceInput(audio), language, capabilities.availableLanguages, prefixLimit, block)
    }

    private fun <T> collection(producer: suspend ProducerScope<T>.() -> Unit): Flow<T> = flow {
        active()
        try {
            owner.withCollection {
                channelFlow(producer).buffer(0).collect { emit(it) }
            }
        } catch (e: LifecycleViolation) {
            if (e.message == "owner closing") throw AsrException.Closed()
            throw AsrException.Protocol("invalid scoped lifecycle")
        }
    }

    override fun transcribeChunks(audio: PcmSource, language: Language, options: TranscriptionOptions): Flow<TranscriptChunk> = collection {
        validateBeamWidth(options.beamWidth)
        validateContext(options.context)
        if (!supportsContext && options.context != null) throw AsrException.Unsupported("context bias unavailable on this backend")
        taskInput(audio, language, LID_PREFIX_FRAMES) { selected, input ->
            var speech = false
            val code = selected.code
            if (code != null) ingest(checkNotNull(input), code, TransportMode.FILE, options.beamWidth, options.context) { packet ->
                val units = (packet as TransportRead.FileUnits).units
                if (units.isNotEmpty()) {
                    speech = true
                    send(TranscriptChunk.Text(units.map { it.publicUnit() }))
                }
            }
            send(TranscriptChunk.Completed(code, if (speech) Completion.SPEECH else Completion.NO_SPEECH, selected.detection))
        }
    }

    override suspend fun transcribe(audio: PcmSource, language: Language, options: TranscriptionOptions): Transcript =
        collectTranscript(transcribeChunks(audio, language, options))

    override fun recognize(audio: AudioInput, language: Language, options: StreamingOptions): Flow<RecognitionUpdate> = collection {
        validateBeamWidth(options.beamWidth)
        validateContext(options.context)
        if (!supportsContext && options.context != null) throw AsrException.Unsupported("context bias unavailable on this backend")
        taskInput(audio, language, AUTO_LIVE_PREFIX_FRAMES) { selected, input ->
            val reducer = RecognitionReducer()
            val code = selected.code
            var speech = false
            if (code != null) ingest(checkNotNull(input), code, TransportMode.LIVE, options.beamWidth, options.context) { packet ->
                for (update in reducer.acceptEvents((packet as TransportRead.LiveEvents).events)) {
                    speech = update.confirmed.isNotEmpty()
                    send(PublicUpdate(update, code, selected.detection))
                }
            }
            send(PublicUpdate(reducer.finish(if (speech) RecognitionCompletion.SPEECH else RecognitionCompletion.NO_SPEECH),
                code, selected.detection))
        }
    }

    override suspend fun detectLanguage(audio: PcmSource, options: LanguageDetectionOptions): LanguageDetection {
        active()
        try { return detectLid(owner, transport, info, lidClasses, sourceInput(audio), options) }
        catch (e: PcmFailure) { throw pcmError(e) }
        catch (e: LifecycleViolation) {
            if (closed.value || e.message == "owner closing") throw AsrException.Closed()
            throw AsrException.Protocol("invalid scoped lifecycle")
        }
        catch (e: TransportFailure) { throw transportError(e) }
    }
    override suspend fun prewarm(language: LanguageCode) { exact(Language.Exact(language)) }
    override suspend fun close() {
        try { owner.close(); closed.value = true }
        catch (e: LifecycleViolation) { throw AsrException.Protocol("cannot close from active task") }
        catch (e: TransportFailure) { closed.value = true; throw transportError(e) }
    }
}

// Validate public task options before claiming PCM or selecting a language;
// Auto no-speech must not bypass the same native request bounds.
internal fun validateBeamWidth(beamWidth: Int?) {
    if (beamWidth != null && beamWidth !in 0..64)
        throw AsrException.InvalidInput("beam width must be in 0..64")
}

internal const val MAX_CONTEXT_BYTES = 4096

internal fun validateContext(context: RecognitionContext?) {
    if (context == null) return
    if (!context.score.isFinite()) throw AsrException.InvalidInput("context score must be finite")
    for (field in listOf(context.title, context.description, context.caption)) {
        if (field == null) continue
        if (field.length > MAX_CONTEXT_BYTES || '\u0000' in field)
            throw AsrException.InvalidInput("invalid context text")
        val bytes = try { field.encodeToByteArray(throwOnInvalidSequence = true) }
        catch (_: CharacterCodingException) { throw AsrException.InvalidInput("invalid context Unicode") }
        if (bytes.size > MAX_CONTEXT_BYTES) throw AsrException.InvalidInput("context field exceeds UTF-8 byte limit")
    }
}

internal fun sourceInput(audio: AudioInput): PcmInput {
    if (audio.format != PcmFormat()) throw AsrException.InvalidInput("core requires 16 kHz mono Float32")
    if (audio is Source) return audio.input
    if (audio is OwnedAudioInput) {
        val source = audio.source as? Source
            ?: throw AsrException.Unsupported("owned input requires an SDK PcmSource factory")
        if (source.format != audio.format || source.replayable)
            throw AsrException.InvalidInput("owned live input requires a canonical single-use source")
        return source.input
    }
    throw AsrException.Unsupported("use an SDK PcmSource factory or an owned capture adapter")
}

internal suspend fun collectTranscript(chunks: Flow<TranscriptChunk>): Transcript {
    val units = mutableListOf<TimedText>()
    var completed: TranscriptChunk.Completed? = null
    chunks.collect {
        when (it) {
            is TranscriptChunk.Text -> units.addAll(it.units)
            is TranscriptChunk.Completed -> completed = it
        }
    }
    val result = checkNotNull(completed)
    val snapshot = units.toList()
    return Transcript(render(snapshot), snapshot, result.language, result.completion, result.languageDetection)
}

internal data class TaskLanguage(val code: LanguageCode?, val detection: LanguageDetection? = null)

internal fun checkFallback(language: Language.Auto, available: Set<LanguageCode>) {
    if (language.fallback != null && language.fallback !in available)
        throw AsrException.Unsupported("fallback language not installed")
}

internal fun resolveAuto(
    detection: LanguageDetection, fallback: LanguageCode?, available: Set<LanguageCode>,
): TaskLanguage {
    val decision = if (detection is LanguageDetection.Detected && detection.language !in available)
        LanguageDetection.Uncertain(UncertaintyReason.NO_SUPPORTED_CANDIDATE, detection.language,
            detection.confidence, detection.examinedFrames) else detection
    return when (decision) {
        is LanguageDetection.Detected -> TaskLanguage(decision.language, decision)
        is LanguageDetection.NoSpeech -> TaskLanguage(null, decision)
        is LanguageDetection.Uncertain -> TaskLanguage(fallback ?: throw AsrException.LanguageUncertain(decision), decision)
    }
}

internal const val AUTO_LIVE_PREFIX_FRAMES = 128_000
