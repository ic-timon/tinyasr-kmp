# G3-06 finite SDK readiness smoke

Timon's 2026-12-31 direction prioritizes SDK regression, not large model
quality or recurring benchmark runs. This is one small actual observation
on the Mac ARM64 baseline: no expanded corpus, thresholds or endurance
claim. Main `d5df903ecbad3cb98142941f685b4f5c2bbc6cbf`; production
source/native build files are unchanged from reviewed #94. Reused exact
locally staged [G3-05 artifacts](G3-05-context.md): JVM JAR
`aa474c7e8025011babe8b271be78cc606beee608643295c018dd3c389d80fff1`,
Native main KLIB
`f99019003030e88a47c10b4fbbb26441b34c858b3b5f5d2cf422903281b865c0`
and its verified cinterop.

macOS 27.2.1 (26B131) ARM64, Xcode 27.2 (27B52), JDK Temurin 21.0.12+8,
Kotlin Toolchain 0.15.0/Kotlin 2.5.0, already verified Rust 1.98.0 static
archive and Native compiler JDK25.0.5.1+2. No new engine build needed;
actual ordinary source-free app compiled with
`./kotlin --shared-cache-dir=<isolated> build -m app -p jvm` and
`-p macosArm64`. Then run actual consumer directly, under
`sandbox-exec -p '(version 1)(allow default)(deny network*)'`:

- JVM: `/usr/bin/time -l <JDK>/bin/java -Duser.home=<isolated>
  -Djava.io.tmpdir=<physical-private> -cp <app,verified SDK,stdlib
  2.5.0,coroutines 1.10.2,serialization core/json 1.11.0 JARs> MainKt
  <empty physical store> <pinned fixture root>`.
- Native: `/usr/bin/time -l <app.kexe> <empty physical store>
  <pinned fixture root>`.

[Sample](../../spikes/g3-06-sdk-smoke/Main.kt) SHA equals both exact
compiled independent source copies. Existing verified English ASR/VAD
bytes and English PCM 120640 frames, synthetic 32000-frame silence,
derived repeated English 578560 frames as in [G3-05](G3-05-context.md).
No LID/TinyPar needed for this narrow stability run.

Both actual consumers passed: first short FILE17/LIVE17; identical
same-mode timed results after legal odd chunk partitions and repeated
recognition; long FILE/chunks/LIVE68 exact same-mode final units (tail
retained, no duplicated units); 2s and derived 16s silence successful
NO_SPEECH, no units; bounded overlapping file and live tasks reached
barriers, cancelling one delivered no false terminal and other completed
exact baseline, owner remained usable; close/reopen restored exact
baseline. No SDK regression observed.

| Single measured observation | JVM | Native |
|---|---:|---:|
| first model open (ms) | 126 | 87 |
| first / reused FILE (ms) | 89 / 61 | 63 / 60 |
| first / reused LIVE (ms) | 1051 / 1043 | 1048 / 1045 |
| reopened model / FILE (ms) | 87 / 58 | 82 / 60 |
| exact process maximum RSS (bytes) | 240762880 | 165675008 |
| full sample process wall (s) | 12.34 | 12.22 |

First open is first in new consumer process, not controlled cold OS cache.
Timing measured with monotonic elapsed around API calls; total process
includes install/setup/all scenarios. Peak RSS is actual `time -l` maximum
resident set size (Darwin bytes), not only heap or model allocation.
Steady resident snapshot unavailable: initial exact-own-PID `ps` inside
network-denied JVM returned Operation not permitted; observer removed
rather than weaken isolation, final both exit 0. No ongoing resident
measurement, no leak-freedom, performance SLA or large corpus claim.

Production/common suites unchanged; #94 actual common77/77,
Native82/82, CI28/28 and strict JNI links remain its separate evidence,
not rerun as this sample-only change. Other-platform, Android actual
devices, Host CI, packaging/publication, audio and release gates untouched.
