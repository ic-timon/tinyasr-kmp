# G2-05 independent AGP APK check (package-only)

This standalone Java app uses the **root** coordinate from the final
unsigned staged Maven repository. It is a packaging fixture, not a
second library build, not a Kotlin/public facade consumer, and does not
invoke JNI or a microphone. Never install/launch it on a device here.
Actual Android runtime is #19; normal Kotlin SDK and minified/R8 release
compatibility remain required in #22/#41.

## Local isolated production stage

Use existing pinned tools and the isolated environment from
[G2-03 consumer instructions](../g2-03-consumer/README.md), including
explicit Playwright cache + disabled GC (no browser runtime). Create a
scratch copy of committed source, prepare pinned upstream source, and
modify **only scratch publisher metadata** as below. No global MavenLocal,
repository publication or SDK/package install.

    work=$(mktemp -d /tmp/tinyasr-android-consumer.XXXXXX)
    mkdir "$work/publisher" "$work/publish-home" "$work/raw-maven"
    git archive HEAD | tar -xf - -C "$work/publisher"
    cp -R spikes/g2-05-android-consumer "$work/consumer"
    cd "$work/publisher"
    python3 - <<'PY'
    from pathlib import Path
    p=Path('tinyasr-kmp/module.yaml')
    s=p.read_text().replace('settings:\n','repositories:\n  - url: mavenLocal\n    publish: true\nsettings:\n',1)
    p.write_text(s.replace('    enabled: false\n    pom:', '    enabled: true\n    group: org.tinyasr.g2check\n    version: 0.0.1-g2-05\n    pom:',1))
    PY
    export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$work/publish-home -Dmaven.repo.local=$work/raw-maven"
    export PLAYWRIGHT_BROWSERS_PATH="$work/browser" PLAYWRIGHT_SKIP_BROWSER_GC=1
    python3 native-build/build.py prepare --source /path/to/pinned-source
    ./kotlin --shared-cache-dir="$KOTLIN_SHARED_CACHE_DIR" publish mavenLocal -m tinyasr-kmp --build-dir="$work/publisher-build"
    python3 native-build/android-package.py stage --build-dir "$work/publisher-build" --repo "$work/raw-maven" --output "$work/final" --group org.tinyasr.g2check --version 0.0.1-g2-05
    python3 native-build/check-android-stage.py --build-dir "$work/publisher-build" --repo "$work/raw-maven" --output "$work/negatives" --group org.tinyasr.g2check --version 0.0.1-g2-05
    (cd "$work/final" && shasum -a 256 -c SHA256SUMS)

The raw MavenLocal operation is only a scratch intermediate of this
fixture, not a valid Android artifact for use/distribution. The adapter
checks the actual release AAR output in the supplied build directory
and re-links both attested archives before deterministic relocation.
Only the separate final stage is consumed; no transform after
signing/upload. To create only a final standalone debug AAR without
any local publication:

    ./kotlin build --build-dir="$work/build"
    python3 native-build/android-package.py aar --build-dir "$work/build" --input "$work/build/tasks/_tinyasr-kmp_aarAndroidDebug/tinyasr-kmp-jvm.aar" --output "$work/tinyasr-kmp-android.aar"

The build's raw AAR still has nested JNI resources due to Toolchain
0.15.0 behavior; do not consume it as the final artifact. Actual final
AAR root includes AndroidManifest.xml, the two JNI libraries, the
original code JAR minus JNI, and proguard.txt containing only explicit
JNI binding/native and C-named exception constructor keep rules.

## Independent consuming app

Move original producer/build paths aside, so no source/build references
can be used. With existing Gradle 9.8.0, AGP 9.2.1, JDK21 and an isolated
Gradle cache (with pinned dependencies warmed), create a disposable SDK
view that omits NDK and Rust/Cargo. Do not auto-download Android SDKs.

    cd "$work"
    mv publisher producer-offline
    mv publisher-build producer-build-offline
    mkdir "$work/sdk-view" "$work/consumer-home" "$work/android-user"
    for part in platforms build-tools platform-tools licenses; do
      test ! -e "$ANDROID_HOME/$part" || ln -s "$ANDROID_HOME/$part" "$work/sdk-view/$part"
    done
    export ANDROID_HOME="$work/sdk-view" ANDROID_SDK_ROOT="$work/sdk-view" ANDROID_USER_HOME="$work/android-user"
    unset TINYASR_RUST_TOOLCHAIN_DIR CARGO_HOME RUSTUP_HOME ANDROID_NDK_HOME ANDROID_NDK_ROOT NDK_HOME
    export PATH=/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin
    ! command -v cargo
    test ! -e "$ANDROID_HOME/ndk"
    cd "$work/consumer"
    gradle --no-daemon --offline -Duser.home="$work/consumer-home" -Pandroid.builder.sdkDownload=false -PfixtureRepo="$work/final" assembleDebug
    apk="$work/consumer/build/outputs/apk/debug/g2-05-android-consumer-debug.apk"
    aar="$work/final/org/tinyasr/g2check/tinyasr-kmp-android/0.0.1-g2-05/tinyasr-kmp-android-0.0.1-g2-05.aar"
    python3 verify-apk.py "$aar" "$apk"
    "$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 -v 4 "$apk"
    "$ANDROID_HOME/build-tools/36.0.0/aapt2" dump badging "$apk"

If normal pinned Maven dependencies are missing from the isolated Gradle
cache, a dependency-only online run (SDK downloads still disabled) can
warm it. The actual initial online build emitted D8/R8 Kotlin 2.5 metadata
warnings; see [evidence](../../docs/evidence/G2-05.md). No warning
suppression, shrinker workaround or compatibility claim: debug packaging
is the measured gate. Do not upgrade AGP/Kotlin or enable minification
without reviewed toolchain decisions.
