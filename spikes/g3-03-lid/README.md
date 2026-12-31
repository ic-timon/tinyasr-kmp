# Public standalone TinyLID (Mac ARM64 JVM / Native)

Add the optional decoded `lid` role (TLID v1 tinylid.bin) to the host's
existing verified ModelManifest or raw local TinyAsrConfig, together with
the required ASR and Silero VAD roles. ModelStore installs/verifies that
role like other files; the existing transport loads the same bounded
owned LID bytes and the VAD. No new native ABI exports or model downloads.

```kotlin
withTinyAsr(installed) { asr ->
    val decision = asr.detectLanguage(
        PcmSource.fromSamples(pcm),
        LanguageDetectionOptions(
            candidates = listOf(LanguageCode("zh-Hans"), LanguageCode("en"), LanguageCode("yue")),
            minimumConfidence = 0.5f,
        ),
    )
    when (decision) {
        is LanguageDetection.Detected -> println(decision.language.value)
        is LanguageDetection.Uncertain -> println(decision.reason)
        is LanguageDetection.NoSpeech -> println("No VAD-detected speech")
    }
}
```

Empty candidates default to the loaded ASR pack's locally available codes
sorted deterministically; explicit standalone candidates may include
other supported LID classes. The class table is read from the same opened
TLID bytes; candidate matching follows the pinned native base/variant
rules, including first listed same-sounding variant. Unsupported candidates
(including a mixed list containing an unsupported code) yield
NO_SUPPORTED_CANDIDATE without attempting input or silently dropping a code.
An actual returned more-exact class is preserved. Probabilities are conditional
on candidates, not calibrated certainty; initial configurable threshold 0.5
is unchanged. For Auto-transcribe/fallback selection see the [Auto task flow](../g3-04-auto/README.md).

Standalone detection claims one PCM source attempt and checks contiguous
bounded frames. The provisional native prefix cap is 479,744 real frames
(largest 512-frame multiple below 480,000; just under 30 seconds). At the
cap, detection stops pulling input without waiting for a further EOF, so a
native no-decision is PREFIX_INCONCLUSIVE, not full no-speech. With normal
EOF, the private detector copy pads only a final incomplete VAD block with
at most 511 zeros; examinedFrames counts real input only. No speech means
the pinned VAD accepted no speech ranges (it filters short sounds), not a
universal acoustic assertion. EOF no-decision is distinct from low
confidence. Use a new/replayable source for later recognition.

A managed owner lease spans source collection and native detect; admitted
synchronous native work may safely settle, but cancellation does not report
success, and close waits for the lease before model release. Unrelated
siblings are unaffected. The native call is not forcibly interruptible.
Optional LID/VAD local paths must be physically resolved absolute regular
files, no implicit network, raw config without lid remains compatible.

## Actual public consumer

Use the [ModelStore sample](../g3-01-model-store/README.md) staging approach;
copy this `project.yaml`, `app/src`, matching platform module file as
`app/module.yaml`, matching `JvmPcm.kt` or `NativePcm.kt` into app source
and the official wrapper. Use the staged actual SDK artifact, existing
isolated pinned caches and network denial. Run against a new physically
resolved empty scratch root and the already verified G0-04 fixture root:

```sh
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p jvm \
  --build-dir="$SCRATCH/consumer-build" -- "$EMPTY_STORE_ROOT" "$PINNED_FIXTURE_ROOT"
# Or use -p macosArm64 for the Native consumer.
```

Actual en/zh/yue/silence fixtures only, and bounded synthetic silence control.
Android/Wasm public actuals remain Unsupported. No model distribution,
hardware, broad quality benchmark, release, or new API freeze.
