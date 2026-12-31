# G2-07 first public JVM consumer (partial #22)

Mac ARM64, macOS 27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0,
Temurin 21.0.12+8, Kotlin Toolchain 0.15.0 / Kotlin 2.5.0, Gradle 9.8.0.
Implementation commit `398508a79df1acb07e8c27f574457c895bca8bc2`;
producer compile snapshot differs only by an extra trailing blank line in
Contract.kt and scratch-only attempted publishing coordinates.

- Existing pinned upstream c2e03f26442ab2e4b9e14c3919a85eede2f86d84;
  network-denied `native-build/build.py prepare --source <pinned source>`
  and `./kotlin --shared-cache-dir=<isolated cache> build -m tinyasr-kmp -p jvm --build-dir=<scratch>`
  compiled actual production and JVM tests.
- Verified native archive key
  `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
  archive SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`,
  ABI10, 12 JNI exports, no test hooks. Dylib SHA256
  `132e23ae2c96ff33e9b74e27a6f5de44c01dac7ee8b525a7ddefaef3cfe32fc5`.
  Actual JAR size 1,166,363 bytes, SHA256
  `8e4bc43a759e861e195b584dede4297952ce9a877980c26cfadaaf05bc64103d`.
  Existing artifact verification `ci.validate.inspect_jar` passed; staging helper
  verified it again into a new scratch-only repository.
- Full multiplatform local publication attempted only in scratch, failed at
  missing compiler runtime under explicit no-network constraint. Instead,
  staged the actual verified JVM JAR with a minimal local locator POM.
  No root GMM, no full publication claim, no user MavenLocal or remote registry.
- Independent scratch Amper and Gradle consumers: same public Main.kt,
  no producer checkout, sources, native builds or friend flags. Commands in
  [sample README](../../spikes/g2-07-public-jvm/README.md). Amper run network
  denied; Gradle offline with local loopback allowed for daemon IPC, external
  network denied. Both compiled and printed
  `PASS public JVM artifact FILE/LIVE/chunks/cancel/reuse/close`.
  English FILE and LIVE each produced 17 units and nonblank text; LIVE
  revisions increased, chunks matched FILE units; second use failed typed,
  cancellation produced no completion, same instance remained reusable,
  scoped close rejected later use and repeated close returned.
- Existing public English fixture from G0-04 (attribution retained) and
  existing decoded models only; no new acquisition:

  | Input | SHA256 |
  | --- | --- |
  | en.f32le | 06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f |
  | en-es-it-pt.tzf | 93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3 |
  | silero_vad.onnx | f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31 |
  | tinypar.tpar | 0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9 |

- Exact committed source: `python3 ci/validate.py common-test --work <scratch> --local-cache <existing isolated cache>`
  via network-denied sandbox: 60/60 model-free common JVM tests.
  `python3 -m unittest discover -s ci -p 'test_*.py'`: 28/28.
  The model-free projection's actual runtime factory explicitly refuses native
  use and is absent from the production artifact; no ASR claim from unit tests.

This is a practical local development increment only. Provisional role IDs,
absolute decoded local paths, explicit language and library PCM factories are
the supported route here. Auto/LID, model store/cache and arbitrary custom
AudioInput ownership are not yet implemented (the latter needs a contract
resolution, not an implicit ownership guard). Native, Android, Wasm public
runtime actuals explicitly reject; public Native and Android consumption,
normal root publication metadata, device acceptance, and complete #22 remain
outstanding. No microphone, personal recording, device/AVD, ASR quality
threshold, expanded corpus, release, or platform support claim.

## Independent review correction

Review reproduced two actual public-artifact failures on the initial build:
a downstream recognition callback could close its own owner (then collect
cancelled and reuse failed Closed); unrelated external close could return
while the suspended downstream callback remained active. The channel producer
lease did not cover the downstream collection boundary.

Commit `41601ac` registers the entire public collection in a structured
owner lease, including terminal delivery. Self-close by the collecting job
or a structured descendant now fails Protocol without destroying the owner.
External close cancels and waits for that scoped collection and releases the
owner without cancelling unrelated siblings. Normal composed Flow emission
does not add a foreign context element (SafeCollector compatibility).
Caller-created detached jobs or downstream buffered/operator stages outside
the SDK flow's collection are not treated as its owned collection.

Fresh network-denied JVM producer build, identical attested archive and
dylib, actual verified JAR SHA256
`a2e5ec52fcba3defab952295dc27e646553321f57d9cb15d9564c6df57f8a4f6`
(1,180,077 bytes). Both newly staged public independent Amper and Gradle
consumers printed
`PASS public JVM artifact FILE/LIVE/chunks/cancel/reuse/close/self-close/external-close`.
The same fixture now covers self-close from composed recognition updates
(including terminal), FILE chunks (including Completed), successful owner
reuse, external close while downstream is suspended, and sibling survival.
A deterministic model-free test held cancellation cleanup behind a barrier
and confirmed disposal waits for it, plus structured-descendant self-close
and closed admission. Exact committed common suite **61/61**.
No change to public signatures, native archive, fixture set, or other gates.
