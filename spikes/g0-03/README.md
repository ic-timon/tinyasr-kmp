# G0-03 feasibility fixture (not SDK implementation)

This directory tests a Rust function returning 42, Kotlin/JVM JNI and
Native cinterop, Android double-ABI packaging, Wasm worker assets and
local Maven publication. It deliberately preserves failed direct packaging
experiments as a control. See [evidence](../../docs/evidence/G0-03.md)
before interpreting a successful compile.

## Reproduce on macOS ARM64, without global installs or external publishing

Requirements used in the actual test: macOS 27.2.1 arm64; Xcode 27.2,
Temurin 21.0.12 with headers; Rust/Cargo 1.98.0 and installed
`aarch64-apple-darwin`, `aarch64-linux-android`, `x86_64-linux-android`,
`wasm32-unknown-unknown` targets; Android SDK Platform 36, build-tools
36.0.0; NDK 28.2.13676358 (r28c); Gradle 9.8.0; Python 3.14.7;
Node 26.10.0; Chrome 159.0.8154.113. Do not install/alter these globally
from this fixture. Use an already prepared development machine, or report
a missing prerequisite. Kotlin internally provisions additional fixed
compiler/JDK and Native dependencies described in the evidence.
Expect several GB of **temporary** tool/dependency downloads on a cold run.

From this fixture directory in a normal local shell:

```bash
set -euo pipefail
fixture="$(pwd)"
work="$(mktemp -d /tmp/tinyasr-g0-03-repro.XXXXXX)"
mkdir "$work/home" "$work/cli"
curl -fLSs https://packages.jetbrains.team/maven/p/amper/amper/org/jetbrains/kotlin/kotlin-cli/0.15.0/kotlin-cli-0.15.0-dist.tgz -o "$work/cli.tgz"
echo "b1bbd3fa495771d4c0f1f35ad45d2457efbde68b0b4dadaa98cf8790db45e3f0  $work/cli.tgz" | shasum -a 256 -c
tar -xzf "$work/cli.tgz" -C "$work/cli"

export KOTLIN_CLI_BOOTSTRAP_CACHE_DIR="$work/bootstrap"
export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$work/home -Dmaven.repo.local=$work/home/.m2/repository"
export KOTLIN_CLI_NO_WELCOME_BANNER=1
export KONAN_DATA_DIR="$work/konan"
export GRADLE_USER_HOME="$work/gradle"
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
unset KOTLIN_CLI_JAVA_HOME || true # use the distribution launcher's pinned JRE
cli() { /bin/sh "$work/cli/bin/launcher.sh" "$@"; }
cli --version
cli data-collection-consent revoke # isolated user.home only
cp -R "$fixture/producer" "$work/producer"
cd "$work/producer"
cli show modules
cli build -m g0-desktop-runtime -p jvm
for platform in jvm android wasmJs macosArm64; do
  cli build -m g0-bridge -p "$platform" -v release
done
cli publish mavenLocal -m g0-bridge -m g0-desktop-runtime
repo="$work/home/.m2/repository"
python3 "$fixture/verify_publication.py" "$repo"
```

The CLI must be allowed to query the process tree of its own compiler
subprocesses. In a restricted execution environment, Java's
`ProcessHandle.descendants()` can fail with `sysctl failed: Operation not
permitted`. The actual spike reran the isolated commands with this specific
sandbox restriction lifted; no global permission or installation was changed.

### Negative controls and staged alternatives

```bash
group="$repo/org/tinyasr/g0spike"
aar="$group/g0-bridge-android/0.0.1/g0-bridge-android-0.0.1.aar"
wasm="$group/g0-bridge-wasm-js/0.0.1/g0-bridge-wasm-js-0.0.1.klib"

unzip -l "$aar" # no root jni in 0.15.0 control
unzip -p "$aar" libs/g0-bridge-jvm.jar > "$work/android-nested.jar"
jar tf "$work/android-nested.jar" | grep '^jni/' # WRONG: nested in JAR
unzip -l "$wasm" | grep resources # empty default/resources/
python3 "$fixture/patch_aar.py" "$aar" "$work/patched-one.aar"
python3 "$fixture/patch_aar.py" "$aar" "$work/patched-two.aar"
cmp "$work/patched-one.aar" "$work/patched-two.aar"

python3 "$fixture/prepare_staged.py" "$work/staged"
cd "$work/staged"
cli do androidStage --module g0-bridge
cli build -m g0-bridge -p android -v release
unzip -l build/tasks/_g0-bridge_aarAndroidRelease/g0-bridge-jvm.aar # still no root JNI
cli do wasmStage --module g0-bridge
cli build -m g0-bridge -p wasmJs
unzip -l build/tasks/_g0-bridge_compileWasmJs/g0-bridge.klib # still no worker files
cli publish mavenLocal -m g0-web-assets

assets="$group/g0-web-assets/0.0.1/g0-web-assets-0.0.1.jar"
jar tf "$assets" | grep '^g0worker/'
python3 "$fixture/browser_worker_smoke.py" "$assets" \
  --chrome "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" \
  --work "$work/browser"

# Patch only a separate copy of the local fixture group, with two corrected
# API/runtime AAR metadata references and a complete SHA256SUMS. This does not
# sign, upload or mutate the original MavenLocal repository.
python3 "$fixture/patch_local_publication.py" "$repo" "$work/candidate-maven"
(cd "$work/candidate-maven" && shasum -a 256 -c SHA256SUMS)
```

### Independent consumers (source-free)

```bash
cp -R "$fixture/toolchain-consumer" "$work/kt-consumer"
cp -R "$fixture/gradle-consumer" "$work/gradle-consumer"
(
  unset ANDROID_NDK_HOME ANDROID_HOME ANDROID_SDK_ROOT
  export PATH=/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin
  # Check that cargo is not on this consumer PATH.
  if command -v cargo; then echo "Remove cargo from consumer PATH before running"; exit 1; fi
  cd "$work/kt-consumer"
  cli run -m jvm-check -p jvm
  cli run -m macos-check -p macosArm64
  cd "$work/gradle-consumer"
  gradle --no-daemon -Dmaven.repo.local="$repo" -Duser.home="$work/home" run
)
```

Each app should print `G0 consumer returned 42`. No dependency points to
the producer checkout or Rust build. The standalone Gradle project is a
consumer test only, not a parallel build system for the library.

### Clean repeat in a second isolated local repository

```bash
cp -R "$fixture/producer" "$work/fresh-producer"
python3 "$fixture/prepare_staged.py" "$work/fresh-staged"
mkdir "$work/rebuild-home"
(
  export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$work/rebuild-home -Dmaven.repo.local=$work/rebuild-home/.m2/repository"
  cache="$work/home/Library/Caches/JetBrains/Kotlin"
  cd "$work/fresh-producer"
  cli --shared-cache-dir="$cache" data-collection-consent revoke
  cli --shared-cache-dir="$cache" publish mavenLocal -m g0-bridge -m g0-desktop-runtime
  cd "$work/fresh-staged"
  cli --shared-cache-dir="$cache" publish mavenLocal -m g0-web-assets
)
python3 "$fixture/compare_publications.py" "$repo" "$work/rebuild-home/.m2/repository"
```

Same host reruns were buildable and metadata-valid but **not byte-identical**;
the comparison reports differences rather than pretending to prove
cross-host publication aggregation. No production configuration is selected
by these experiments.

## Approved adapter follow-up (ADR-0001)

See [follow-up evidence](../../docs/evidence/G0-03-adapters.md). The previous
negative controls are deliberately retained. Given the two actual local
Maven repositories from the clean-build steps above, use the adapter itself:

~~~bash
cd "$fixture"
mkdir "$work/adapter"
adapt="$work/adapter"
first="$repo"
second="$work/rebuild-home/.m2/repository"
python3 -m unittest test_adapters -v
for run in first second; do
  if [ "$run" = first ]; then r="$first"; else r="$second"; fi
  for role in common android macos-arm64 desktop-macos-arm64 web; do
    python3 package_adapters.py stage "$r" "$adapt/$run-$role" "$role"
  done
done
python3 package_adapters.py merge "$adapt/final" \
  "$adapt/first-common" "$adapt/second-android" "$adapt/first-macos-arm64" \
  "$adapt/second-desktop-macos-arm64" "$adapt/first-web"
(cd "$adapt/final" && shasum -a 256 -c SHA256SUMS)
# Must fail before emitting a new repository: duplicate authority.
if python3 package_adapters.py merge "$adapt/rejected" \
  "$adapt/first-common" "$adapt/second-common" "$adapt/second-android" \
  "$adapt/first-macos-arm64" "$adapt/second-desktop-macos-arm64" "$adapt/first-web"; then
  echo "ERROR: duplicate producer accepted"; exit 1
fi
test ! -e "$adapt/rejected"
# Repeat with identical slice inputs; expected identical final files.
python3 package_adapters.py merge "$adapt/repeat" \
  "$adapt/first-common" "$adapt/second-android" "$adapt/first-macos-arm64" \
  "$adapt/second-desktop-macos-arm64" "$adapt/first-web"
diff -qr "$adapt/final" "$adapt/repeat"
~~~

These roles model single-authority assembly on one host, not an assertion
that Windows/Linux platform runners work. The fixture coordinate, expected
file sets, ABI names, version, and roles are deliberately pinned. MavenLocal
bookkeeping is excluded and final checksums generated once. No upload or
signing is performed by the adapter. Use the final local repository in the
existing independent Gradle and Kotlin Toolchain consumer commands above
(replace MavenLocal repo path with "$adapt/final").

### Independent APK consumer

With AGP 9.2.1, Gradle 9.8.0, JDK 21.0.12, Android SDK 36 and build-tools
36.0.0, use an isolated Gradle cache/user home (cold caching requires network).

~~~bash
cp -R "$fixture/android-consumer" "$adapt/android-consumer"
cd "$adapt/android-consumer"
gradle --no-daemon -PfixtureRepo="$adapt/final" assembleDebug
apk="$adapt/android-consumer/build/outputs/apk/debug/g0-android-consumer-debug.apk"
unzip -l "$apk" | grep 'lib/'
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 -v 4 "$apk"
~~~

No dependency references the producer project. Must see both native
libg0stub.so entries and zipalign verification success. For a *disposable*
isolated emulator only, optional 16 KiB runtime smoke:

~~~bash
export ANDROID_AVD_HOME="$adapt/avd" ANDROID_USER_HOME="$adapt/android-user"
export ADB_SERVER_PORT=5038
mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME"
echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd \
  -n tinyasr_g0_fixture \
  -k 'system-images;android-36.1;google_apis_playstore_ps16k;arm64-v8a' \
  -p "$ANDROID_AVD_HOME/tinyasr_g0_fixture.avd"
"$ANDROID_HOME/emulator/emulator" -avd tinyasr_g0_fixture -no-window \
  -no-audio -no-boot-anim -no-snapshot -no-snapshot-save -port 5580 \
  -gpu swiftshader_indirect &
adb="$ANDROID_HOME/platform-tools/adb"
"$adb" -s emulator-5580 wait-for-device
# Wait for sys.boot_completed=1 before continuing; confirm this is the new emulator.
"$adb" -s emulator-5580 shell getconf PAGE_SIZE
"$adb" -s emulator-5580 install "$apk"
"$adb" -s emulator-5580 shell am start -W -n spike.consumer/.ProbeActivity
"$adb" -s emulator-5580 logcat -d -s G0Fixture:I
"$adb" -s emulator-5580 emu kill
~~~

Require actual page size 16384 and logcat "JNI returned 42". Do not run
against a personal or pre-existing emulator. Missing emulator/system image
or hypervisor access is a blocker; do not globally install tools or claim
execution. Only arm64 emulator runtime was tested.

### Explicit Web consumer

The sidecar JAR is the same-version Maven artifact, not a KLIB resource.
The extractor checks coordinate, metadata and hashes then creates
g0worker/worker.js and g0worker/g0stub.wasm, with web-assets.json recording
the identity. Mount the extracted tree at the static base of your Web app,
keeping relative Worker/Wasm paths. No bundler-specific integration is
claimed by this smoke.

~~~bash
cd "$fixture"
python3 package_adapters.py web "$adapt/final" 0.0.1 0.0.1 "$adapt/web"
python3 browser_worker_smoke.py "$adapt/web" \
  --chrome "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" \
  --work "$adapt/browser"
~~~

Browser test must execute a real loopback Worker and return 42. It uses a
temporary browser profile; do not use a personal browser session.

### Exact publication graph regression

Against the two existing clean fixture publications:

~~~bash
cd "$fixture"
python3 test_publication_graph.py "$first" "$second" "$adapt/graph-regression"
~~~

This runs real stages and two positive assemblies, plus stage/merge negative
controls with missing root redirects and malformed leaf references. Modified
slice manifests deliberately have matching hashes, to ensure the independently
declared graph contract (not digest validity alone) prevents a bad assembly
from emitting a success marker.

The graph regression also exercises strict slice manifest decoding (no
duplicate JSON keys, exact schema/types/paths/digests) and exclusive atomic
merge publication. Negative stage/merge cases leave no destination or
abandoned temporary output; existing directories are preserved.
