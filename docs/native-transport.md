# G2-04 · macOS ARM64 Kotlin/Native transport

Actual `NativeTransport` in `src@macosArm64` uses the registered G2-01
C ABI v10 static cinterop. The four opaque C types from `cnames.structs`
are held **only in private Kotlin fields/typed child wrappers**; callers
of internal `RecognitionTransport` never receive pointers or borrowed
C memory. No public facade/model provider/cache, no JNI dependency or
additional platform loader.

- One model `Mutex` protects local model creation/metadata/LID/close and
  child count. Each child has its own `Mutex`; the model is immutable
  after initialization, so independent sessions execute separate native
  operations concurrently. Model busy close explicitly rejects before
  releasing anything; child is counted until its actual C destructor
  returns. Session gate → model gate on close only; model gate never
  acquires child gate. `SessionOwner` closes children before disposal
  and, with `ManagedSession`, owns the common structured cancellation
  and exactly-once release. Direct child close is cancellation-shielded
  and idempotent; no forced free of a running native operation. Raw
  resource ownership is internal, not a public security capability.
- `NativeTransport.open` uses explicit local model/VAD paths with optional
  TinyPar before publication; optional LID model/VAD bytes copied/pinned
  during native copied-load. Partial open releases acquired model/LID on
  failure; exact local language code checked against metadata rather than
  implicit upstream base-language substitution. Candidate order preserved;
  raw syntax and limits consistent with JNI. No provider/download,
  automatic fallback, confidence threshold or standalone LID lease
  policy here (future public task layer #28).
- Standard UTF-8 strict encode (reject embedded NUL/unpaired surrogate,
  bound size before allocation), temporary NUL-terminated C arena. C
  borrowed result copied and strictly decoded under owning lock before
  next C call. No replacing `toKString` for native JSON; native paths/error
  strings not exposed in typed diagnostics. C invalid text, native
  failure, unavailable LID, overflow/format and resource limit map to
  internal `TransportFailure` categories. Raw PCM copied before finite
  [-1,1] validation and pinned only for synchronous C call; no retained
  caller buffer. Limits (16k push, 480k LID frames, 32 MiB LID/VAD bytes,
  4096 path/candidate bytes, 128 code bytes, 4 MiB packet bytes, beam ≤64)
  provisional same as JNI; at most 4096 children per Native model.
- Native FILE next NULL interpreted through `TransportDecoding` phase;
  LIVE push/finish nullable result is backend failure, valid `[]` is an
  owned packet; retain at most one decoded pending LIVE packet. LID
  returns typed candidate/NoDecision/error, rc0 does not classify entire
  input. Shared parser, PCM canonical scheduling, model lease/session
  state and semantic completion stay common, no parallel ASR business
  implementation. Native monotonic callback uses actual Darwin clock.

No native call interruption mid-Rust is promised. Native operations run
synchronously on the caller's coroutine thread; `ManagedSession` shields
already-admitted calls and waits for settlement before free. Actual
cancellation test places a controlled barrier inside admitted managed
operation **before** calling real C push, then releases it after owner
cancellation, proving no successful result or early destructor while
admitted call settles. It is not a test of native mid-call interruption.
Standalone LID access is model-gate serialized; future public task
lease/cancellation design remains separate.

See [independent internal Native consumer](../spikes/g2-04-consumer/README.md)
and [G2-04 evidence](evidence/G2-04.md) for actual external local-only
artifact validation with test-only compiler friend-module access. Normal
public facade consumer remains #22, no stable target or publication claim.

## JVM macOS ARM64 runtime (G2-03)

The JVM internal entry is JvmTransport.open(...). It calls
JvmRuntime.ensureLoaded() before opening the already-loaded JNI bridge;
JniTransport.open remains the lower-level adapter used by explicit
platform JNI tests. Android loading and final public facade remain separate
gates. No caller supplies a dylib path or enables a test library on the
production JVM entry.

- Amper declares a JVM-only generated resource directory. The adapter
  force-links the attested G2-01 macOS archive via production G2-02 C JNI
  bridge, verifies exact twelve exports, thin arm64 Mach-O, stable install
  name, exact system dependency set and linker ad-hoc signature; no test
  hooks, model weights or native archive in the JVM JAR. Only the
  classpath JAR's exact runtime manifest and dylib entries are used.
- The runtime chooses the **JVM's** OS and architecture, not the hardware
  outside the JVM (e.g. Rosetta x86_64 is unsupported). Only Mac ARM64 is
  enabled. Manifest schema 1, C ABI 10, strict bounded bytes/size/SHA,
  archive provenance fields, and Mach-O CPU/filetype are checked before
  native admission; actual C ABI is checked after loading. Expected bytes
  are anchored to the trusted producer JAR; a writable hash manifest is
  not independent publisher authenticity. Signed release/artifact
  verification is a later gate.
- Load from the same local JAR and classloader that defines both runtime
  and bindings, not classpath lookup or a supplied path. Reject duplicate,
  missing or unexpected native entries. Strict length and SHA while
  streaming into an exclusive owner-only private directory under the
  resolved JVM temporary root. Reject a final symlinked root, and
  validate every physical directory from filesystem root to the resolved
  temp root with NOFOLLOW unix uid/mode: directory type, owner root or
  effective UID (fixed macOS /usr/bin/id -u), and no group/world write
  unless sticky and trusted-owner. A 0700 child of a 0777 nonsticky
  ancestor is unsafe. Trusted root-owned sticky /private/tmp is valid.
  Unknown attributes or identity are rejected. Do not reuse/overwrite an
  existing executable or create a shared persistent cache. The mapped macOS file is unlinked on success and failure,
  after System.load returns. A single synchronized state per classloader
  caches success or failure; latch attempted state before any loading,
  including fatal JVM errors that propagate rather than being converted
  to typed transport errors. Never retry a partially loaded binary.
  Do not mix manual/raw/test native loading and automatic packaged
  loading in the same classloader: JNI prebound methods cannot be
  re-attributed by this loader, even when ABI versions match.
  Independently defined classloaders get independent extraction paths.
  Actual separate classloaders passed ABI resolution; no guarantee about
  hot reload, arbitrary classloader designs, classloader unloading,
  fat JAR rewriting, setuid JVM deployments or malicious
  same-process/same-user/root interference. This is a POSIX ancestry
  check on a trusted host, not an ACL audit, mount-security or general
  filesystem race guarantee; hostile ACLs/mounts/admin are out of scope.
- Current link deployment minimum = macOS 27.2 from the validated Xcode
  SDK. Older macOS, Intel Mac, Windows/Linux, alternate JDKs and general
  distribution/signing remain unverified; do not infer target support.
  No normal public API consumer claim (#22).

See [G2-03 evidence](evidence/G2-03.md) for exact results and
[standalone JVM CLI check](../spikes/g2-03-consumer/README.md) for the
scratch-only test-friendly consumer.

## Android packaged runtime boundary (G2-05)

AndroidTransport.open calls the internal AndroidRuntime loader before
the existing shared JNI adapter. Check candidate API >=23, 64-bit
process and advertised supported ABI (arm64-v8a or x86_64); Android's
native library namespace/linker selects the actual process ABI from
the APK. No caller-supplied path, arbitrary extraction or file search.
Only System.loadLibrary("tinyasr-jni") and actual ABI10 check; same
binding classloader required. Synchronized one-attempt admission caches
success/typed failure, and escaping fatal JVM errors cannot authorize
a retry. Do not combine manual/raw/test loading with packaged loading
in one classloader. The host tests inject inert admission lambdas,
check concurrent/repeated admission, unsupported API/ABI, link/ABI failure
and fatal failure latch, **not Android native execution**.

The actual local final AAR contains both ABI libraries aligned to 16 KiB
and narrow consumer rules for the JNI binding names and C-named exception
constructors. Actual independent AGP debug APK contains exact uncompressed
native bytes and passes 16 KiB ZIP alignment. D8/R8 metadata warnings
with Kotlin2.5/AGP9.2.1 are a real compatibility finding, not silently
suppressed. No minimum-device/API support, native recognition, Kotlin
public consumer or minified/R8 release claim; #19, #22 and #41 retain
these gates. No microphone permissions requested.
