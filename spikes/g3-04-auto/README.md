# Auto language and explicit installed-pack catalog (provisional G3)

Existing one-pack `withTinyAsr(installed)` supports Auto when its optional
TinyLID role is installed. A host with several verified packs can use the
provisional explicit catalog overload:

```kotlin
withTinyAsr(listOf(englishPackWithLid, mandarinPack)) { asr ->
    val result = asr.transcribe(
        PcmSource.fromSamples(pcm),
        Language.auto(LanguageDetectionOptions(
            candidates = listOf(LanguageCode("en"), LanguageCode("zh-Hans")),
            minimumConfidence = 0.5f,
        )),
    )
    println(result.language)
    println(result.languageDetection)
    println(result.text)
}
```

Pack language ownership is exact and non-overlapping, at most one pack bears
the LID role. The catalog validates actual runtime metadata from each
verified pack **sequentially** at open, closes those preflight models, and
keeps no permanently loaded catalog model. Each task opens its necessary
actual pack; Auto uses the designated detector pack, reuses it if selected,
otherwise closes it before opening the chosen pack. No implicit model fetch,
no guessed pack priorities, no mixed-language recognition or mid-session
code switching. Existing single-config and single-installed entry points
remain source compatible. This is a provisional local provider, not a
frozen cache/eviction API or persistent prewarm guarantee.

Auto explicit candidates must be exactly installed ASR codes and supported
by TinyLID. Empty candidates default to sorted actual installed codes.
An unrecognized candidate or unavailable returned variant is typed uncertain;
no guess. Low confidence and bounded-no-decision yield LanguageUncertain
unless the host explicitly supplies an installed fallback. Fallback retains
the actual uncertainty in all updates and final transcript, and reports the
selected language. Complete EOF/no VAD-detected speech produces one terminal
NO_SPEECH with null language and explicit NoSpeech decision, no ASR session.

The task claims its input once. FILE/chunks use the existing aligned 479744
frame prefix (just under 30s); LIVE uses a provisional aligned 128000 frame
prefix (8 seconds of supplied audio). At the cap no extra EOF is required
and no-decision is PREFIX_INCONCLUSIVE. This bounds SDK prefix memory and
supplied-audio startup duration, not wall-clock latency of a stalled host
source or model load/processing. A fixed real-sample buffer, rendezvous
handoff, optional boundary suffix and at most one pending producer chunk
retain exact original frames; the private detector VAD padding is never
replayed into ASR. Original source is collected once, replay starts at frame
zero, then continues the same source. No second recording. The catalog
lease spans selection, replay, session, and terminal delivery; close cancels
and awaits owned work, unrelated siblings survive. Already admitted native
calls may settle safely.

## Actual public consumer

Follow the [ModelStore](../g3-01-model-store/README.md) staging approach:
copy this project, app source, selected platform module as app/module.yaml,
matching JvmPcm.kt or NativePcm.kt, and official wrapper into a new isolated
scratch consumer. Use a verified staged actual public SDK artifact, existing
pinned caches, network denial, a physically resolved new empty directory and
the existing G0-04 local fixture root.

```sh
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p jvm \
  --build-dir="$SCRATCH/consumer-build" -- "$EMPTY_STORE_ROOT" "$PINNED_FIXTURE_ROOT"
# Or -p macosArm64 for Native.
```

The sample installs already verified English+LID/VAD and Mandarin packs,
tests explicit vs Auto FILE/LIVE/chunks, actual Mandarin second-pack
selection, uncertainty/fallback/no-speech, exact boundary replay of synthetic
silence plus existing English, single-use source, cancel and close. No new
assets, expanded corpus or calibration, no microphone/device, no SDK
publication. Android/Wasm and other target support remain outstanding.
