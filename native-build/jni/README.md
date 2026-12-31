# G2-02 · Internal JNI boundary (C ABI v10)

`bridge.c` is the shared thin JVM/Android native bridge. Kotlin source
`tinyasr-kmp/src@jni` is an actual Kotlin Toolchain alias `[jvm, android]`,
not two platform copies. JNI is an implementation detail behind
`RecognitionTransport`; public facade, model provider/cache, library
loader, AAR/JAR packaging, Native/Wasm transport and device tests are
separate gates. Nothing auto-loads, downloads, captures or publishes.

## Ownership and errors

- JNI tokens are positive monotonically allocated IDs in one protected
  registry (no reuse, no pointer casts). Types: model, file, live, LID.
  Native pointer never leaves C. Short registry lock admits an active
  call before per-object mutex; independent sessions do not share an
  inference mutex. Close rejects stale/wrong-kind/busy handles, and
  model close rejects live children. Child count is released **after**
  native child destruction so a concurrent model close cannot race it.
  No global free-on-error: exact owned allocation released on failure.
  These are process-internal implementation tokens, not a security
  capability against arbitrary untrusted code in the same JVM.
- ASR model opens from explicit local recognizer/VAD file paths (optional
  TinyPar set before model publication, rolled back on failure). LID
  model/VAD bytes copied and freed after native copied-load/setup.
  No public asset-provider, path discovery or model-cache policy.
  The caller must supply its authorized/validated assets. C API handles
  model parse failure; bridge generic diagnostic omits raw error path.
- Input UTF-8 encoded with strict standard UTF-8, not modified UTF-8.
  Embedded NUL and malformed UTF-8/surrogates reject. C validates raw
  byte inputs again. Path and code length bounded. Language is exact
  code among loaded model metadata (no implicit base/variant selection),
  ordered LID candidates passed to native, no fallback or threshold logic.
- Copy PCM range with `GetFloatArrayRegion` before native call, checking
  offset/count without overflow and **copied** finite samples in [-1,1].
  Provisional bounds: 16,000 push frames, 480,000 LID frames (native
  30s maximum; not the public LID horizon), beam 0..64, 4,096 path/candidate
  bytes, 128 language bytes, 32 MiB LID/VAD byte-array limit, 4 MiB returned
  UTF-8 bytes and 4096 simultaneous resource handles. Empty push/LID
  PCM rejected at this raw boundary; normal empty source finishes via
  common ingestion and typed semantic classification remains above it.
- C borrowed UTF-8 string copied into JVM `byte[]` before another C call
  or release; no `NewStringUTF`. Native live push/finish NULL is backend
  failure, `[]` is valid packet. Native FILE `next=NULL` on valid handle
  is AwaitingInput before finish and Drained after; no native finish on
  abort. Invalid handle cannot masquerade as NULL EOF. C validates native
  UTF-8 and Kotlin decodes strictly; shared `TransportDecoding` owns the
  event grammar, not JNI. LID rc0 is NoDecision (null return, explicit
  NaN probability output), rc1 candidate+confidence, rc-1 error; no
  full-input no-speech conclusion from rc0 alone.
- Generic ASCII JNI exception diagnostics map to internal TransportFailure
  INVALID_REQUEST (bad validation, stale/busy), RESOURCE_LIMIT (oversized
  native wire result), PROTOCOL (native malformed UTF-8/invalid result),
  BACKEND (native failed operation), UNSUPPORTED (missing JNI or LID).
  Allocation failures remain allocation errors, not fabricated EOF.
  No upstream error string/path leaks in production API.
- `JniSession` stores at most one decoded live packet; uses existing
  `ManagedSession` and `SessionOwner` for finish/close idempotence,
  cancellation and scoped release. C raw duplicate finish, push after
  finish, file push before pending drain and direct busy close reject.
  Raw busy close does not wait behind an in-flight operation; normal
  `ManagedSession.close` already waits for operation settlement then
  releases once. `JniTransport.close` idempotent after successful release;
  wire/live and FILE semantics are not conflated. Native functions run
  synchronously on caller thread; dispatcher/load/cache policy later.

## Actual scratch links and tests

Follow [native build prerequisites](../README.md) to prepare exact source
and static tasks. On Mac arm64 with pinned JDK/NDK and optional isolated
Rust root, choose an absolute scratch build dir:

    ./kotlin build --build-dir="$work/build"
    ./kotlin do nativeAndroidArm64 -m tinyasr-kmp --build-dir="$work/build"
    ./kotlin do nativeAndroidX64 -m tinyasr-kmp --build-dir="$work/build"

For each link, `native-build/jni-link.py` first calls the actual reviewed
static build `--verify-only` path; only attested exact input-key archives
are eligible. It links the complete archive with pinned Clang/NDK,
restricts externally exported native functions to the twelve JNI entries,
checks exact exports and target architecture, and on Android validates
16 KiB PT_LOAD. Exclusive atomic install of new scratch library; no
packaging or signing. Example Mac production/test links:

    archive="$work/build/tasks/_tinyasr-kmp_nativeMacArm64@tinyasr-build/native"
    python3 native-build/jni-link.py --target macos-arm64 --archive-dir "$archive" --output "$work/libtinyasr-jni.dylib"
    python3 native-build/jni-link.py --target macos-arm64 --archive-dir "$archive" --output "$work/libtinyasr-jni-test.dylib" --test-hooks

Android analog uses target `android-arm64-v8a` / `android-x86_64` and
corresponding `nativeAndroidArm64` / `nativeAndroidX64` task output,
output `.so`, **no test-hooks**. Android link checks aren't device runtime
or AAR validation. Test hooks compile only into isolated Mac test library
(three additional JNI exports for synthetic Unicode/NULL/limit copy,
registry count and deterministic active-operation gate).

Prepare actual smoke from **already available, authorized** pinned model
cache (no fetch):

    python3 native-build/jni/prepare-smoke.py --models /path/to/verified-local-cache --output "$work/smoke"

Verifies six compressed/decoded model SHA/size in upstream.lock and uses
existing licensed public PCM preparer; output models directory has a
BMP + supplementary Unicode path to exercise real filesystem encoding.
No model weights, new audio, transcriptions or binaries committed.

    python3 scripts/test-project.py -p jvm -m tinyasr-kmp --include-classes=io.github.ictimon.tinyasr.internal.jni.JniBridgeTest \
      --jvm-args="-Dtinyasr.jni.test.library=$work/libtinyasr-jni-test.dylib -Dtinyasr.jni.test.fixtureRoot=$work/smoke -Dtinyasr.jni.test.referenceRoot=$PWD/spikes/g1-01/results -Xcheck:jni" --build-dir="$work/build"
    python3 scripts/test-project.py -p jvm -m tinyasr-kmp --include-classes=io.github.ictimon.tinyasr.internal.jni.ProductionJniSmokeTest \
      --jvm-args="-Dtinyasr.jni.production.library=$work/libtinyasr-jni.dylib -Dtinyasr.jni.test.fixtureRoot=$work/smoke -Xcheck:jni" --build-dir="$work/build"

Production smoke must run in a **separate JVM** from test-hook library
so method resolution cannot accidentally use test library symbols. Both
suites opt in only with explicit scratch path properties; unconfigured
native tests are JUnit assumptions (aborted, not claimed as passed real
inference). Pure UTF-8 test always runs. No automatic loader: #17 owns
runtime package resolution and loading. See [G2-02 evidence](../../docs/evidence/G2-02.md).
