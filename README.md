# TinyASR KMP

A Kotlin Multiplatform SDK in development for the on-device
[TinyASR](https://github.com/dkaraush/tinyasr) speech recognition engine.

**Private development, not a published SDK.** Real independent SDK
consumers run on macOS ARM64 (JVM and Native), iOS ARM64 Simulator,
Linux x64/ARM64 JVM on standard Ubuntu 24.04 runners (glibc 2.39),
Chromium (Kotlin/Wasm, using an explicitly approved pinned upstream
development Wasm), and the supplemental Android ARM64 16KiB emulator
ordinary public SDK probe. Android x86_64 and physical ARM64 runtime
plus full native reference/lifecycle requirements remain open. No stable
platform or release-date promise.
The **v0.1.0-alpha.1 local core candidate** has now been generated and
consumed on Mac ARM64 (JVM and Native) at the maintainer-approved private
Maven coordinate `top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1`.
Android ARM64 emulator evaluation and iOS/Chromium development previews
remain outside this initial distribution scope, as does Linux JVM development evidence. No release, tag or
public distribution has been approved. See the
[candidate scope and checklist](ROADMAP.md#alpha1-候选范围与检查清单).

See the [evidence matrix](docs/platform-matrix.md) and [current status](docs/status.md).

## Quickstart

The pre-release Kotlin base package is `top.aporia.tinyasr`,
with optional `.audio`, `.packs` and non-public `.internal` packages.
The Maven group is also `top.aporia.tinyasr`, with artifact families
`tinyasr-kmp`, `tinyasr-audio` and `tinyasr-model-<pack>`. Earlier
private artifacts use superseded Kotlin/Maven namespaces; rebuild SDK and
optional packs together, in new private staging locations (no compatibility
shim before release). No published namespace ownership is implied.

For the initial Mac ARM64 core-only candidate, follow the
[private Maven staging and ordinary consumer recipe](spikes/alpha1-local-maven/README.md)
to generate a repository in isolated scratch. Both independent Kotlin
Toolchain and Gradle KMP consumers resolved the root coordinate from
that private repository. It is **not available from a public registry**.
The core artifact contains no model weights or audio module; supply
explicit models/optional private packs using the guides below.


The task-oriented API accepts 16 kHz mono Float32 PCM. Core recognition
requires neither microphone permissions nor an implicit model download. Choose the matching locally staged SDK
and optional model artifacts from the platform guides below.

For example, an ordinary consumer with the local JVM Latin and Mandarin
pack dependencies can compose automatic language selection without
manually naming weights or model roles:

```kotlin
import top.aporia.tinyasr.*
import top.aporia.tinyasr.packs.LatinPack
import top.aporia.tinyasr.packs.MandarinPack

// In a coroutine; samples is a FloatArray of canonical PCM.
val installed = ModelStore(privateExistingDirectory)
    .install(ModelSet.auto(LatinPack, MandarinPack))

withTinyAsr(installed) { asr ->
    val result = asr.transcribe(PcmSource.fromSamples(samples), Language.English)
    asr.recognize(PcmSource.fromSamples(samples)).collect { update ->
        // Render the revisable recognition update.
    }
}
```

`recognize` uses Auto for the configured model set; exact language and
explicit detection/fallback options are also available. The same task
facade includes `transcribeChunks`, `detectLanguage` and scoped/long-lived
reuse and cancellation. See [public JVM example](spikes/g2-07-public-jvm/README.md),
[public Native example](spikes/g2-07-public-native/README.md),
[Auto](spikes/g3-04-auto/README.md), and
[task context / optional TinyPar](spikes/g3-05-context/README.md).

Default common models are VAD/LID only. Add the separate paragraph pack
dependency and compose it explicitly when wanted:

```kotlin
import top.aporia.tinyasr.packs.ParagraphPack
ModelSet.auto(LatinPack, MandarinPack, shared = listOf(ParagraphPack))
```

Available private pack descriptors are Latin (en/es/it/pt), Mandarin
(zh-Hans/zh-Hant) and Cantonese (yue). Installed packs share verified
content-SHA blobs. No model weights are in the core SDK or Git; no
implicit download, remote discovery or global asset registry. Explicit
local/host-provided sources are also supported: see
[ModelStore](spikes/g3-01-model-store/README.md) and
[optional bounded download/cache via host transport](spikes/g3-02-download/README.md).

### Platform guides and actual ordinary consumers

| Platform | Select model packs / host source | Current evidence |
|---|---|---|
| JVM macOS ARM64 | [Local JARs](model-packs/jvm/README.md): top-level typed packs with their own bundled source | Actual source-free JVM recognition and bundled packs |
| Linux JVM x64/ARM64 | Explicit existing local model paths | [Actual ordinary source-free FILE/LIVE/close](spikes/linux-x64-jvm/README.md) on Ubuntu 24.04 (glibc 2.39), unsigned development artifacts |
| Android ARM64/x86_64 | [Local AARs](model-packs/android/README.md): `AndroidModelPacks(applicationContext)`, `packs.latin`, `packs.mandarin`, optional `packs.paragraph` | [Ordinary APK](spikes/android-public-consumer/README.md) and default/optional pack build; [actual ARM64 emulator SDK probe](docs/evidence/G2-07-android-arm64-sdk.md), physical/x86_64 pending |
| macOS ARM64 Native and iOS ARM64 | [Apple KLIB + bundles](model-packs/apple/README.md): explicit `--layout v2`, `AppleModelPacks(hostBundle)` scoped accessors | Actual Mac bundled packs; actual [iOS standalone simulator](spikes/g4-01-ios-simulator/README.md) and [UIKit host](spikes/g4-02-ios-host/README.md); physical iPhone/iPad untested |
| Browser Kotlin/Wasm (`wasmJs`, not JS-IR) | [Local KLIB + static packs](model-packs/web/README.md): `BrowserModelSetConfig` with explicit same-origin module/Worker, verified Wasm, pack set and host source | Actual pinned private Chromium Worker and ordinary typed consumer; strict fresh-source Wasm reproducibility/Safari still open |

Browser configuration uses `withTinyAsr(config)` with the same public
task APIs, an explicit `BrowserByteSource` (host-owned Blob/bytes) or
explicit same-origin resource helper, and its own bounded cache. It does
not silently use a local filesystem ModelStore or fetch arbitrary models.
See the [Web example](model-packs/web/README.md).

### Optional microphone capture

`tinyasr-audio` is a separate one-way dependency on the core, with
host-owned permission, foreground authorization and scoped capture.
A [Linux x64/ARM64 PulseAudio candidate](spikes/linux-x64-audio/README.md) has
actual no-device source-free factory/JNI evidence with runner-private
verified test libraries; no system-installed host or physical microphone
proof. For a host-approved and explicitly armed microphone:

```kotlin
micHost.withMicrophone { mic ->
    asr.recognize(mic).collect { update -> /* render */ }
}
```

The app supplies platform permission/lifecycle observations and any
required session configuration; a first grant does not automatically
start capture. No hidden permission requests, retries, background capture,
recording persistence or upload. Stop drains; cancel aborts. See the
[optional audio module](tinyasr-audio/README.md) for actual platform
factories, permission boundaries and precise evidence. macOS foreground
capture was observed in separate authorized validation apps; current
public factories still have physical/privacy acceptance open. Android
and iOS audio are compile/link-only, Web synthetic-media only.

## Build locally

Use the pinned Kotlin Toolchain 0.15.0 standalone wrapper (Amper),
Kotlin 2.5.0 and toolchain details in
[toolchain.lock.json](toolchain.lock.json). Native setup uses the locked
source, Rust, JDK and platform SDKs; no alternate primary Gradle library
build. See [native build setup](native-build/README.md),
[testing and isolated environment setup](docs/testing.md), and
[approved Android/Web packaging adapters](docs/adr/0001-amper-packaging-adapters.md).

Before any vendor wrapper invocation, even help/version, explicitly
choose trusted isolated bootstrap/shared caches, home and Maven locator.
Use an existing verified toolchain; do not install global SDK components
or use personal browser caches. Example, after setting the prerequisites
and dedicated absolute scratch/cache paths documented above:

```sh
export KOTLIN_CLI_BOOTSTRAP_CACHE_DIR="$ISOLATED_BOOTSTRAP"
export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$PRIVATE_HOME -Dmaven.repo.local=$PRIVATE_REPO"
export KOTLIN_SHARED_CACHE_DIR="$ISOLATED_KOTLIN_CACHE"
export PLAYWRIGHT_BROWSERS_PATH="$PRIVATE_BROWSER_CACHE"
export PLAYWRIGHT_SKIP_BROWSER_GC=1
python3 native-build/build.py prepare --source "$PINNED_SOURCE"
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" build -m tinyasr-kmp \
  -p jvm -p macosArm64 --build-dir="$PRIVATE_BUILD"
python3 scripts/test-project.py -m tinyasr-kmp -p jvm -p macosArm64 \
  --build-dir="$PRIVATE_TEST_BUILD"
```

Use the platform guides' private staging commands for ordinary consumers;
do not substitute raw Android AAR or manual native library paths for
verified packaging. The local Mac v0.1 acceptance environment is fixed
and approved; hosted Mac CI remains a separate unresolved follow-up.
The release gates, real Android/desktop/browser/physical-device checks,
normal Maven consumption and all remaining privacy work stay open.
[Windows x64 DLL packaging](spikes/windows-x64-jvm/README.md) succeeded,
but its production loader remains disabled. Linux Native is blocked on
the official pinned Kotlin/Native LLVM archive (HTTP 404).

## Progress and contributions

- [Technical plan and acceptance criteria](docs/plan.md)
- [Roadmap and release gates](ROADMAP.md)
- [Engineering status](docs/status.md) and [platform matrix](docs/platform-matrix.md)
- [Milestones](https://github.com/ic-timon/tinyasr-kmp/milestones) and
  [issue backlog](https://github.com/ic-timon/tinyasr-kmp/issues)
- [Execution and evidence protocol](CONTRIBUTING.md)

## License

Original TinyASR KMP project code: [Apache-2.0](LICENSE).
[NOTICE](NOTICE), [upstream inventory](docs/third-party/NOTICE.md), and
[fixture NOTICE](tests/fixtures/NOTICE.md) record separate third-party
terms and attributions, including CC BY 4.0 speech and CC BY-SA 4.0
references. The SDK license does not relicense those files or model inputs.
No model weights or production native artifacts are distributed here.
