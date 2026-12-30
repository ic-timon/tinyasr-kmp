# G2-03 · Independent JVM artifact check (internal seam only)

This separate Kotlin Toolchain CLI application resolves the actual published
JVM JAR via a scratch-only local Maven coordinate. It is **not** a production
module, public API consumer or release. Until #22, the compiler friend path
points only to the published JAR to exercise the internal platform entry
`JvmTransport.open` (not a caller-supplied dylib). No producer source copied
to the consumer. For the approved architecture and other platform limits see
[ADR-0001](../../docs/adr/0001-amper-packaging-adapters.md).

## Reproduce with pre-existing pinned tools, scratch only

Follow the isolated environment setup in
[G2-04](../g2-04-consumer/README.md). The commands below assume
`KOTLIN_SHARED_CACHE_DIR`, `KOTLIN_CLI_BOOTSTRAP_CACHE_DIR`, `JAVA_HOME`,
`KONAN_DATA_DIR`, Android SDK/NDK and the pinned Rust toolchain are already
configured in isolated scratch, and the approved pinned source/model caches
exist. Do not install tools, alter global MavenLocal or publish remotely.

```sh
work=$(mktemp -d /tmp/tinyasr-jvm-consumer.XXXXXX)
mkdir "$work/publisher" "$work/publish-home" "$work/local-maven" "$work/reference"
git archive HEAD | tar -xf - -C "$work/publisher"
cp -R spikes/g2-03-consumer "$work/consumer"
cp kotlin "$work/consumer/kotlin"
cp spikes/g1-01/results/{en,zh,yue,silence,en-repeat}.jsonl "$work/reference/"
cd "$work/publisher"
# Only scratch publication metadata differs; do NOT enable repo publishing.
python3 - <<'PY'
from pathlib import Path
p=Path('tinyasr-kmp/module.yaml')
s=p.read_text().replace('settings:\n','repositories:\n  - url: mavenLocal\n    publish: true\nsettings:\n',1)
p.write_text(s.replace('    enabled: false\n    pom:', '    enabled: true\n    group: org.tinyasr.g2check\n    version: 0.0.1-g2-03\n    pom:',1))
PY
export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$work/publish-home -Dmaven.repo.local=$work/local-maven"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser" PLAYWRIGHT_SKIP_BROWSER_GC=1
python3 native-build/build.py prepare --source /path/to/pinned-source-checkout
python3 native-build/jni/prepare-smoke.py --models /path/to/authorized-verified-model-cache --output "$work/smoke"
./kotlin --shared-cache-dir="$KOTLIN_SHARED_CACHE_DIR" publish mavenLocal -m tinyasr-kmp --build-dir="$work/publisher-build"
cd "$work"
mv publisher producer-offline
mv publisher-build producer-build-offline
cd consumer
jar="$work/local-maven/org/tinyasr/g2check/tinyasr-kmp-jvm/0.0.1-g2-03/tinyasr-kmp-jvm-0.0.1-g2-03.jar"
test -f "$jar"
python3 prepare-negative-jars.py "$jar" "$work/negative-jars"
export TINYASR_JVM_CHECK_NEGATIVE_JARS="$work/negative-jars"
python3 - "$jar" <<'PY'
import json,sys
from pathlib import Path
p=Path('jvm-check/module.yaml')
s=p.read_text().replace('    version: 2.5.0\n','    version: 2.5.0\n    freeCompilerArgs:\n      - '+json.dumps('-Xfriend-paths='+sys.argv[1])+'\n')
p.write_text(s)
PY
export TINYASR_JVM_CHECK_FIXTURES="$work/smoke" TINYASR_JVM_CHECK_REFERENCE="$work/reference"
unset TINYASR_RUST_TOOLCHAIN_DIR RUSTUP_HOME CARGO_HOME ANDROID_HOME ANDROID_SDK_ROOT ANDROID_NDK_HOME
export PATH=/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin
if command -v cargo; then echo 'Remove Cargo from consumer PATH'; exit 1; fi
./kotlin --shared-cache-dir="$KOTLIN_SHARED_CACHE_DIR" run -m jvm-check -p jvm --build-dir="$work/consumer-build"
```

The two JVM resource entries are `tinyasr/runtime/macos-arm64/manifest.txt`
and `libtinyasr-jni.dylib` in that same directory. They originate from the
actual registered attested static archive -> production JNI link ->
JVM fragment resources -> JAR, not an added external runtime directory.
No model weights or test-hook binary in the JAR. The normal public-facade
consumer remains #22. Never manually preload a raw/test JNI library into
a classloader that uses the packaged loader: JNI prebound methods
cannot be re-attributed by this loader. Use a trusted POSIX temp
ancestry (root/current effective UID owners; writable only if sticky).
The independent check also tries explicitly unsafe 0777 and private
0700-under-0777 test roots in disposable classloaders, with no native
admission or residue.
