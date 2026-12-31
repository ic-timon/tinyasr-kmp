# Offline ModelStore (provisional G3)

Host owns a physically resolved, existing private directory and a trusted
manifest of the decoded local model pack. A pack revision key should identify
the particular pack, not just a catalog revision shared by multiple packs.

```kotlin
val manifest = ModelManifest(
    revision = packRevision,
    languages = listOf(LanguageCode("en"), LanguageCode("es")),
    files = listOf(
        ModelFile("asr", asrSize, asrSha256),
        ModelFile("vad", vadSize, vadSha256),
    ),
)
val store = ModelStore(privateCanonicalDirectory)
val installed = store.install(
    manifest,
    mapOf("asr" to ModelInput.LocalFile(asrPath), "vad" to ModelInput.Bytes(vadBytes)),
    expectedRevision = packRevision,
)
withTinyAsr(installed) { asr ->
    val transcript = asr.transcribe(PcmSource.fromSamples(pcm), Language.English)
    println(transcript.text)
}
// In a later session, reopen with the same trusted manifest:
val again = store.open(manifest, expectedRevision = packRevision)
```

Use the actual complete language list, exact SHA-256 (lowercase hexadecimal)
and byte sizes of the decoded pack; optional roles are `paragraph` and
`lid` (see [public TinyLID](../g3-03-lid/README.md)). Paths are absolute, regular, and must not traverse symlinks.
There is no implicit catalog, decompression, download, cache, repair, eviction
or public registry. Source bytes are copied at ModelInput.Bytes construction;
file copying and re-verification use bounded 64 KiB blocks. ModelStore I/O
is synchronous on the caller's context; use an appropriate dispatcher.

A new revision directory is reserved exclusively. Existing revisions,
symlinks and incomplete revisions are never overwritten. After all copied
files verify, the exact manifest receipt is written and closed; a final
exclusive `ready` directory is the commit point. Readers require that marker,
the exact expected receipt and every file's size and SHA-256. Failures attempt
cleanup of only the new revision's known owned files and directory. A process
crash can leave an incomplete revision that the SDK refuses; no crash
durability, automatic repair, or recursive cleanup is promised.

`ModelMissing` means absent/incomplete, `ModelCorrupt` means size/hash
differs, `ModelRevisionMismatch` means expected revision/receipt/declared
languages differ, `ModelUnavailable` means inaccessible/unsupported
filesystem operation; invalid manifest/input fields fail InvalidInput.
Opening an InstalledModel re-verifies before native open and compares
actual reported model languages. This is integrity against the host-supplied
trusted manifest, not signature/remote provenance. The host must keep the
private directory stable while in use. Neither path-based native loading
nor this local store protects against a concurrent hostile writer or
host modifications after verification. Raw path TinyAsrConfig remains
source-compatible; provisional model-provider types are not frozen.

## Actual public consumer smoke

Follow the existing [JVM](../g2-07-public-jvm/README.md) or
[Native](../g2-07-public-native/README.md) production build and scratch
staging instructions. Copy this project's `project.yaml` and `app/src`
into a new scratch consumer, copy the matching `platforms/jvm.module.yaml`
or `platforms/native.module.yaml` as `app/module.yaml`, and the matching
`JvmPcm.kt` or `NativePcm.kt` into `app/src`. Copy the official Kotlin
wrapper. Set existing isolated toolchain/dependency and explicit scratch
Maven locator, as before; do not use global MavenLocal. Run:

```sh
# root and fixture are existing physically resolved absolute paths.
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p jvm \
  --build-dir="$SCRATCH/consumer-build" -- "$EMPTY_STORE_ROOT" "$PINNED_FIXTURE_ROOT"
# Or substitute -p macosArm64 for the Native consumer.
```

The smoke creates only new revisions in the supplied empty scratch store.
It modifies only its own tiny synthetic fixture for corruption/symlink
negative controls, then installs/reopens the existing pinned English pack and
runs real FILE/LIVE. No expanded corpus or quality benchmark. No model weights
in repository/artifact. Android and Wasm local-store actuals remain explicitly
Unsupported; Mac-only evidence is not an Android/public-release gate.
