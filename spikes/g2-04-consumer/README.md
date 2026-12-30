# G2-04 · Independent local Native artifact check (internal seam only)

This small macOS ARM64 KMP application is **not** a production module,
public SDK consumer or release. It consumes actual production Kotlin +
registered cinterop KLIB artifacts from a deliberately scratch-only
MavenLocal coordinate. At this stage the transport is internal, so the
fixture compiler explicitly marks the *published KLIB* as a friend module
for test access. No production source copied into the consuming app, no
public API expansion or invisible-reference suppression. The normal
public API consumer gate (#22) remains outstanding.

## Reproduce, scratch only

Use validated host/installations from `toolchain.lock.json`; preexisting
isolated `KOTLIN_CLI_BOOTSTRAP_CACHE_DIR`, `KONAN_DATA_DIR` and explicit
Kotlin dependency cache `KOTLIN_SHARED_CACHE_DIR` (not the user's default
shared tool/cache directories). Set `JAVA_HOME`, `ANDROID_HOME`, pinned
`ANDROID_NDK_HOME`, and optional exact `TINYASR_RUST_TOOLCHAIN_DIR` as in
[native build setup](../../native-build/README.md). No installation from
this harness. Prepare only authorized local source/model cache paths;
models and speech fixture bytes never enter the artifact repository.

From committed project root (for a reviewed staged snapshot use `git
checkout-index --all --prefix="$work/publisher/"` instead of archive):

```sh
work=$(mktemp -d /tmp/tinyasr-native-consumer.XXXXXX)
mkdir "$work/publisher" "$work/publish-home" "$work/local-maven" "$work/reference"
git archive HEAD | tar -xf - -C "$work/publisher"
cp -R spikes/g2-04-consumer "$work/consumer"
cp kotlin "$work/consumer/kotlin"
cp spikes/g1-01/results/{en,zh,yue,silence,en-repeat}.jsonl "$work/reference/"
cd "$work/publisher"
# Change ONLY scratch publication metadata; never enable publishing in repo.
python3 - <<'PY'
from pathlib import Path
p = Path('tinyasr-kmp/module.yaml')
s = p.read_text().replace('settings:\n', 'repositories:\n  - url: mavenLocal\n    publish: true\nsettings:\n', 1)
s = s.replace('    enabled: false\n    pom:', '    enabled: true\n    group: org.tinyasr.g2check\n    version: 0.0.1-g2-04\n    pom:', 1)
p.write_text(s)
PY
export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$work/publish-home -Dmaven.repo.local=$work/local-maven"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser" PLAYWRIGHT_SKIP_BROWSER_GC=1
python3 native-build/build.py prepare --source /path/to/pinned-source-checkout
python3 native-build/jni/prepare-smoke.py --models /path/to/authorized-verified-model-cache --output "$work/smoke"
./kotlin --shared-cache-dir="$KOTLIN_SHARED_CACHE_DIR" publish mavenLocal -m tinyasr-kmp --build-dir="$work/publisher-build"
test -d "$work/local-maven/org/tinyasr/g2check"
cd "$work"
mv publisher producer-offline
mv publisher-build producer-build-offline
cd consumer
klib="$work/local-maven/org/tinyasr/g2check/tinyasr-kmp-macosarm64/0.0.1-g2-04/tinyasr-kmp-macosarm64-0.0.1-g2-04.klib"
test -f "$klib"
# Exact published dependency path as compiler friend; test-only access.
python3 - "$klib" <<'PY'
from pathlib import Path
import json,sys
p=Path('native-check/module.yaml')
p.write_text(p.read_text()+'    freeCompilerArgs:\n      - "-friend-modules"\n      - '+json.dumps(sys.argv[1])+'\n')
PY
export TINYASR_NATIVE_CHECK_FIXTURES="$work/smoke" TINYASR_NATIVE_CHECK_REFERENCE="$work/reference"
unset TINYASR_RUST_TOOLCHAIN_DIR RUSTUP_HOME CARGO_HOME ANDROID_HOME ANDROID_SDK_ROOT ANDROID_NDK_HOME
# Use a host Java/Xcode/Kotlin-only PATH without cargo. Adjust existing
# Python/JDK tooling paths to your host if necessary, not Rust/Cargo.
export PATH=/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin
if command -v cargo; then echo 'Remove Cargo from consumer PATH'; exit 1; fi
./kotlin --shared-cache-dir="$KOTLIN_SHARED_CACHE_DIR" run -m native-check -p macosArm64 --build-dir="$work/consumer-build"
```

All producer Kotlin/native source and toolchain locks unchanged; only the
scratch publisher's `module.yaml` differs (explicit isolated `mavenLocal`
group/version/enablement). Do not publish to any remote repository, sign,
or tag. Inspect `cinterop-tinyasr.klib` inside scratch repository; the
embedded `default/targets/macos_arm64/included/libtinyasr.a` must have
G2-01 expected attested archive hash. The ordinary compiler dependency and
friend paths both point to the published Native KLIB, not producer
source or classes. App still runs after producer/build original paths are
absent. Consumer has no Cargo/Android SDK/NDK and no JNI runtime loader.

Actual probes: pinned en/zh/yue/silence and synthetic en-repeat from
already licensed fixtures, exact FILE and same-mode LIVE final timed
units versus G1 C reference; LID rc/code/confidence. Long FILE tail 4×17,
LIVE Replace68 + EOU. Actual same-owner independent sessions, busy-model
close, cancellation of admitted native operation with test-only barrier
before actual C push, escaped child state, repeated close/finish and
failed-open/reopen. No arbitrary capture/model-data downloads, device,
SDK release or normal public API consumption claim.
