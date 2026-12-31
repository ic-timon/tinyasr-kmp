# Explicit optional model download/cache (provisional G3)

A host that wants network acquisition supplies its own cancellable transport,
an exact source identity, and trusted compressed **and decoded** pins. There
is still no implicit download in ModelStore.open or openTinyAsr.

```kotlin
val request = ModelDownload(
    manifest, // existing G3-01 decoded ModelManifest
    listOf(
        CompressedModelFile("asr", pinnedAsrUrl, compressedAsrSize, compressedAsrSha256),
        CompressedModelFile("vad", pinnedVadUrl, compressedVadSize, compressedVadSha256),
    ),
)
val fetcher = ModelFetcher { exactSource ->
    hostTransport.stream(exactSource) // cold Flow<ByteArray>, each chunk 1..65536 bytes
}
val installed = store.download(request, fetcher, expectedRevision = packRevision)
withTinyAsr(installed) { asr ->
    println(asr.transcribe(PcmSource.fromSamples(pcm), Language.English).text)
}
```

Source identities are explicit public HTTPS strings (no credentials, query,
fragment or implicit URL construction). The SDK does not implement HTTP,
follow redirects or validate TLS: host transport must apply its own network
policy and honor Flow cancellation. Exact compressed pins and decoded pins
are verified; ordinary subsequent opens remain offline.

Each role is streamed into an exclusively owned temporary file in the new
revision directory, checked for size and SHA-256, then decoded through bounded
buffers and verified again for decoded size and SHA-256. One complete gzip
member (bounded header metadata, CRC32 and ISIZE trailer) is accepted;
truncation, trailing bytes and concatenated members are rejected. No
compressed temporary files are retained on success. Standard JDK Inflater
and Native system zlib handle DEFLATE; there is no new dependency.

One ModelStore instance serializes identical same-revision requests and
deduplicates the fetches; conflicting in-flight pins or an existing downloaded
receipt mismatch fail ModelRevisionMismatch. Separate stores/processes are
not deduplicated; the exclusive revision reservation prevents overwrite. A
verified existing decoded offline install can satisfy a request without any
fetch, but has no compressed-source provenance. Downloaded revisions use a
distinct exclusive ready marker plus a size/SHA256 binding to the source
receipt; missing/altered receipt fails even ordinary offline open. A corrupt/incomplete existing
revision is never automatically removed, replaced or repaired; choose a
different revision or have the host inspect its own store.

Failures/cancellation before commit clean only this transaction's known files.
Cancellation arriving after the ready marker may leave a fully verified cache,
which is reusable on retry. This is not crash durability, cache eviction,
resumable partial downloads, or protection from a concurrent hostile writer.
Use a dedicated physically resolved private root. Disk I/O/decoding is
synchronous on caller context; use an appropriate dispatcher. No SDK model
cache budget or Auto/LID change, no API freeze.

## Actual local smoke

Follow the existing [ModelStore sample](../g3-01-model-store/README.md)
staging approach: copy this `project.yaml`, `app/src` and
`platforms/jvm.module.yaml` or `platforms/native.module.yaml` as
`app/module.yaml`, plus corresponding `JvmFiles.kt` or `NativeFiles.kt`
as an app source. Use the official wrapper, a verified staged actual SDK
artifact, isolated existing caches and a new dedicated empty store root.
The fixture root contains existing G0-authorized pinned compressed HF
`en-es-it-pt.tzf.gz`, `silero_vad.onnx.gz`, `tinypar.tpar.gz`; the PCM root
is the existing G0-04 fixture used in prior SDK regression.

```sh
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p jvm \
  --build-dir="$SCRATCH/consumer-build" -- \
  "$EMPTY_STORE_ROOT" "$VERIFIED_COMPRESSED_ROOT" "$PINNED_PCM_ROOT"
# Or substitute -p macosArm64 for the Native consumer.
```

The sample maps each exact declared URL to an already verified local file;
no remote server is contacted. It exercises malformed gzip and transport
failure controls, cancellation/retry, concurrent dedup, a no-fetch cache hit,
and real FILE/LIVE with the existing English fixture. No new models or
expanded corpus. Android/Wasm local-store and gzip actuals remain Unsupported.
