package tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import tinyasr.internal.lifecycle.SessionOwner
import tinyasr.internal.pcm.*
import tinyasr.internal.transport.*

// Pinned raw bridge cap is 480000 frames; native VAD processes complete
// 512-frame blocks. Largest aligned prefix never exceeds that cap.
internal const val LID_VAD_BLOCK = 512
internal const val LID_PREFIX_FRAMES = 479_744

internal data class LidPrefix(val pcm: FloatArray, val examinedFrames: Long, val eof: Boolean)

/** A cold, finite source is attempted once, bounded before native execution.
 * Seeing the exact horizon ends the collection without asking for a further
 * chunk/EOF. A compliant upstream flow is unwound by the standard operator. */
internal suspend fun lidPrefix(input: PcmInput): LidPrefix {
    currentCoroutineContext().ensureActive()
    val chunks = input.claim()
    val guard = CollectorGuard(currentCoroutineContext().job)
    val samples = FloatArray(LID_PREFIX_FRAMES)
    var filled = 0
    var reached = false
    try {
        flow {
            chunks.collect { chunk ->
                guard.enter()
                try {
                    guard.checkActive()
                    if (reached) throw PcmFailure(PcmFailureKind.INVALID_FLOW, "PCM emitted after LID prefix ended")
                    emit(chunk)
                    guard.checkActive()
                } catch (failure: Throwable) {
                    // Standard takeWhile uses a private cancellation control
                    // exception when its predicate returns false. Preserve it
                    // only after our exact planned horizon; the outer guard
                    // still rejects any unrelated exception propagated out.
                    if (reached && failure is CancellationException) throw failure
                    throw guard.poison(failure)
                } finally { guard.leave() }
            }
        }.takeWhile { chunk ->
            guard.checkActive()
            if (chunk.firstFrame != filled.toLong())
                throw PcmFailure(PcmFailureKind.INVALID_INDEX, "noncontiguous LID prefix")
            val count = minOf(chunk.frameCount, LID_PREFIX_FRAMES - filled)
            chunk.copyInto(samples, filled, 0, count)
            filled += count
            reached = filled == LID_PREFIX_FRAMES
            !reached
        }.collect()
        guard.seal()
        guard.checkActive()
        guard.complete()
    } catch (failure: Throwable) { throw guard.poison(failure) }
    // Native Silero processes only whole 512-frame blocks. At actual EOF
    // zero-pad only this private detector copy so no source tail is skipped.
    // examinedFrames remains the original number of real source frames.
    val padded = if (filled == 0) 0 else ((filled + LID_VAD_BLOCK - 1) / LID_VAD_BLOCK) * LID_VAD_BLOCK
    return LidPrefix(samples.copyOf(padded), filled.toLong(), !reached)
}

internal suspend fun detectLid(
    owner: SessionOwner,
    transport: RecognitionTransport,
    info: TransportInfo,
    classes: List<String>,
    input: PcmInput,
    options: LanguageDetectionOptions,
): LanguageDetection = owner.withCollection {
    if (!info.supportsLid || classes.isEmpty()) throw AsrException.Unsupported("LID model unavailable")
    if (options.candidates.size > 4096) throw AsrException.InvalidInput("LID candidate list exceeds native limit")
    val candidates = if (options.candidates.isEmpty()) info.languages.sorted() else options.candidates.map { it.value }
    val usable = classes.filterNot { it in NON_LANGUAGE_CLASSES }
    // Never pass an empty candidate list (that would silently ask native
    // for every class). Unknown explicit/default codes are not dropped.
    if (candidates.isEmpty() || candidates.any { c ->
        !validLidCode(c) || c.lowercase() in NON_LANGUAGE_CLASSES || usable.none { allowsLid(c, it) }
    }) return@withCollection LanguageDetection.Uncertain(UncertaintyReason.NO_SUPPORTED_CANDIDATE, null, null, 0)
    var candidateBytes = 0
    for (code in candidates) {
        candidateBytes += code.length + if (candidateBytes == 0) 0 else 1
        if (candidateBytes > 4096) throw AsrException.InvalidInput("LID candidate list exceeds native limit")
    }
    // The actual native pick may return a more exact class when the caller
    // requested a broad base; first listed same-sounding variant wins.
    val outputs = usable.mapNotNull { cls ->
        candidates.firstOrNull { allowsLid(it, cls) }?.let { listed ->
            if (listed.length >= cls.length) listed else cls
        }
    }.toSet()
    val prefix = lidPrefix(input)
    currentCoroutineContext().ensureActive()
    if (prefix.pcm.isEmpty()) return@withCollection LanguageDetection.NoSpeech(0)
    // Admission before shielding: already admitted native operation may
    // finish, but owner close cancels this lease and awaits its release.
    val result = withContext(NonCancellable) { transport.detectLanguage(prefix.pcm, candidates) }
    currentCoroutineContext().ensureActive()
    when (result) {
        TransportLidResult.NoDecision ->
            if (prefix.eof) LanguageDetection.NoSpeech(prefix.examinedFrames)
            else LanguageDetection.Uncertain(UncertaintyReason.PREFIX_INCONCLUSIVE, null, null, prefix.examinedFrames)
        is TransportLidResult.Candidate -> {
            if (result.language !in outputs || !result.probability.isFinite() || result.probability !in 0f..1f)
                throw AsrException.Protocol("invalid native LID decision")
            val code = LanguageCode(result.language)
            if (result.probability < options.minimumConfidence)
                LanguageDetection.Uncertain(UncertaintyReason.LOW_CONFIDENCE, code, result.probability, prefix.examinedFrames)
            else LanguageDetection.Detected(code, result.probability, prefix.examinedFrames)
        }
    }
}
