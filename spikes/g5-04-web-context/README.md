# Actual Web task context and optional TinyPar (Related #40)

The pinned ABI10 prebuilt exports both task-local context setters and
`tinyasr_set_para`. This is the existing public API, not a new task
contract. For explicit or automatic language:

```kotlin
val result = asr.transcribe(pcm, Language.auto(),
    TranscriptionOptions(context = RecognitionContext(
        title = "Three people", description = "Car accident")))
```

The Worker validates finite score and each UTF-8 field (4096 bytes,
no embedded NUL or lone surrogate) before creating the task. Calls the
actual pinned native FILE/LIVE setters on the new child before any PCM;
all-null or all-empty clears per native semantics. No shared model
mutation, implicit context retention, SDK text insertion, logging or
numeric bias default promise. Kotlin validates before claiming source,
including Auto no-speech.

TinyPar is explicitly optional: supply a PARAGRAPH asset using the
existing pinned ModelPack and BrowserByteSource (in an explicit single
pack or common compatible ModelSet dependency). Worker checks its
bytes and adds it to the private ASR model with actual
`tinyasr_set_para` before any child exists. The combined ASR/VAD/optional
paragraph input bound remains 64MiB. No default extra load or
per-task mutation. Default Web common resources remain VAD/LID-only. The separate
[opt-in ParagraphPack](../../model-packs/web/README.md#explicit-optional-tinypar)
adds the exact resource explicitly. Existing
common parser/reducer keeps native raw timed units, join/newline,
Replace and ordered EOU; the wrapper does not fabricate formatting or
EOU and does not turn EOU into completion.

## Reproduce and evidence

Use the isolated private producer publication and ordinary source-free
consumer same as [Web Auto](../g5-04-web-auto/README.md), with this
directory's [Main.kt](Main.kt). Run the actual private browser
smoke with `--catalog --paragraph` (not --pack-resources). This adds the
existing pinned TinyPar gzip, 714826 bytes SHA256
`cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50`,
decoded 809036 bytes SHA256
`0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9`.

Actual macOS ARM64 offline Kotlin Toolchain 0.15/Kotlin 2.5.0 private
KLIB publication and separate public consumer compile/link passed.
KLIB 373501 bytes SHA256
`5c92490bef04cafd5711271052692afecf6181d62ce7738abf89385ae0eed935`;
application Wasm 3160330 bytes SHA256
`c405d4daecc9378d31a35556a176d0aa5e1b6207fc038a25fd3dd748d4efa98a`.

Actual isolated Chromium headless shell 1248 with pinned non-release
API10 Wasm, existing locked English PCM and two repetitions separated
by synthetic two seconds of silence ([attribution](../../tests/fixtures/NOTICE.md)).
Actual context changed recognized timed units for FILE and LIVE;
all-empty context and following defaults restored exact same-mode
baseline. Auto with verified TinyPar and context matched biased
explicit FILE timed words. With/without TinyPar, same-mode raw timed
words matched and all four actual EOU events were identical. The
fixture produced no newline units (zero observed), so no demonstrated
visual formatting improvement; no new claim of actual raw Replace
packet count. Monotonic public revisions and one successful terminal.
NaN/NUL/oversized UTF-8 rejected before claim, even Auto no-speech,
then valid reuse collected the source once. Four model source calls,
TinyPar fetched only when selected ASR opened (not detector).
The prior single-pack public FILE17/LIVE17 lifecycle/cancellation and
invalid-context preclaim regression rebuilt against the same KLIB and
passed. No changes to common or native/JVM/Android code, no additional
model quality, throughput or arbitrary-language claims.

No new downloads, raw weight commits, remote publication, default
browser caches, external browser network, hardware/microphone,
Safari/mobile or fresh attested Wasm release. #40 remains open.
