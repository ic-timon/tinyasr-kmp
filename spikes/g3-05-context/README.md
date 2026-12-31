# Task-local context and optional TinyPar (provisional G3)

Use a verified local model, then set context on the task rather than
mutating a model or session shared by callers.

```kotlin
withTinyAsr(installedModel) { asr ->
    val result = asr.transcribe(
        PcmSource.fromSamples(pcm),
        Language.English,
        TranscriptionOptions(context = RecognitionContext(
            title = "Meeting with Acme",
            description = "Project Atlas",
        )),
    )
    println(result.text)
}
```

The same context option is available for chunks and streaming. Title,
description, and caption are optional raw local strings (each at most
4096 UTF-8 bytes, no embedded NUL or invalid Unicode). Score must be
finite; nonpositive uses the pinned library default. Native context
bias affects full-context beam decoding, not a guaranteed correction or
a forced vocabulary. No SDK persistence, network or logging of context.
A subsequent task with omitted or all-empty context starts clear, even
on the same model. Auto passes context only into its selected ASR task.

TinyPar is **opt-in at model open**, via verified optional `paragraph`
manifest role or explicit local config role. Omit that role for ordinary
unformatted upstream output. The model is never changed mid-session;
no shared mutable formatting flag. With the role present, upstream may
emit joined newline units and a finish Replace of committed history.
The SDK preserves actual timed units, join, newline and replacement
semantics; it does not manufacture formatting or strip raw words.
EOU notifications are upstream events in either mode, not terminal
completion; they may be absent. The usual terminal occurs only after
finish/drain.

## Actual public consumer

Follow [G3-04 staging](../g3-04-auto/README.md): create an isolated
source-free consumer with this `project.yaml`, matching platform module
as `app/module.yaml`, `app/src/Main.kt`, matching PCM helper and official
wrapper; consume a locally staged actual public artifact. Run using
existing isolated toolchain/cache, a new physical empty store root and
the existing locked PCM/model scratch, with network denied:

```sh
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p jvm \
  --build-dir="$SCRATCH/consumer-build" -- "$EMPTY_STORE_ROOT" "$PINNED_FIXTURE_ROOT"
# or -p macosArm64
```

Only existing English, synthetic silence and derived repeated English
fixtures are used. This smoke requires observed context effect then
exact clear/default recovery, invalid-option rejection before source
claim, timed raw output preserved and EOU observed with/without TinyPar.
See [actual evidence](../../docs/evidence/G3-05-context.md). No quality,
device, other-platform or publication claim.
