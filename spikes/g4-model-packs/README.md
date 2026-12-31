# Composable local model packs (provisional)

Supply exact asset descriptors and explicitly bind the byte source once, in the
pack integration rather than in every recognition call. The same shared
descriptor can be a dependency of more than one language pack.

```kotlin
val set = ModelSet.auto(englishPack, mandarinPack)
val installed = ModelStore(privateExistingDirectory).install(set)
withTinyAsr(installed) { asr ->
    asr.recognize(mic).collect { update -> /* render update */ }
}
```

Here `mic` is a host-authorized SDK-owned audio input, not a permission request.
An explicit language or configured `Language.auto(options, fallback)` stays
available. A missing/conflicting source or incompatible common roles fails
before recognition. No source discovery, implicit fetch, or automatic mic use.
See [Usage.kt](Usage.kt) for fully specified pinned English and Mandarin packs.
No standard downloadable pack artifacts are published in this change.

`ModelPack` binds exact revision, API 10, language ownership, asset role,
decoded size/SHA256, optional compressed size/SHA256, dependencies and source.
`ModelSource.local(directory)` reads exact named files;
`ModelSource.resources(anchor, "/packs/common/")` on JVM reads exact named
classpath resources anchored to an explicit caller class. For Apple Native
the host resolves its bundle directory and uses the local source. A host-owned
remote transport can implement `ModelSource` as a cold bounded byte flow;
the SDK does not resolve URLs or choose transport or redirects. A gzip
descriptor selects the existing strict bounded gzip decoder; otherwise the
source supplies decoded bytes.

The automatic catalog has one owner per exact ASR language, explicit compatible
VAD/LID and, if present, compatible paragraph assets. It reuses the existing
single detector owner internally. Open verifies real model metadata; it does
not silently infer language support from descriptors alone. Exact model source
names are safe flat relative names, not paths. Dependency descriptors cannot
refer to ASR language packs. Compatibility is exact decoded size and SHA for
shared roles, not the model name.

The private store's `.tinyasr-blobs-v1/<decoded-sha>/content` contains one
verified copy per content SHA, with exclusive ready markers. A distinct
`.tinyasr-packs-v1/<revision>` binds the resolved dependency graph and asset
identities, independent of the selected detector owner. Existing local revisions
and download receipts are unchanged. Reopening revalidates the marker and
bytes; a corrupted/incomplete blob is never silently repaired. A failed set
does not return an installed catalog; previously completed verified blobs and
packs may remain for explicit retry. Cache-hit content verification does not
prove that a particular compressed resource or remote origin was fetched.
No eviction, cross-process dedup scheduling or hostile tree mutation guarantee:
the host supplies a stable exclusive private directory. Separate instances
may fail exclusive creation rather than overwrite. No public registry, bundled
weights in SDK platform leaves, or new license/distribution claim.

## Source-free local consumer

Use the existing [G3 Auto sample staging](../g3-04-auto/README.md) instructions,
but replace the app source with Usage.kt (name it Main.kt), the matching
JvmResources.kt or NativeResources.kt and the existing G3 JvmPcm.kt or
NativePcm.kt. For JVM only, put the already verified `silero_vad.onnx` and
`tinylid.bin` into scratch app resources `packs/common/` (never commit or
upload them). Native uses the already verified local directory. Use a separate
empty physical store root for each run and existing English/Mandarin PCM.
The sample compares each automatic LIVE final against the same explicit
language and checks an explicit second install does not refetch. Platform
pack distribution, Android/iOS/Wasm resource integration and runtime remain
separate gates.

## Verified local evidence

Mac ARM64, Kotlin Toolchain 0.15.0 / Kotlin 2.5.0, pinned ABI 10 Rust archive.
Isolated fresh consumer roots, network denied. Actual local staged JAR
1,452,571 bytes SHA256
`88c4dbcbe4ad99a5fcd5bbd239102e36116ba483040153e42e21c1a853ee2fbb`;
Native main KLIB 391,195 bytes SHA256
`7eb045eb7af1af67478f466664926db810284cd9febe92a4df5aac060fc12dfd`.
Existing embedded Native interop SHA256
`33468cd9579019adaa077c24877a9d34cf02cf0a7de90fe93048574ee14e683d`;
JVM attested JNI resource unchanged. Both actual ordinary consumers (no friend
or producer source) reported Auto en 17, zh-Hans 11 timed units, exactly equal
to their own explicit same-mode LIVE result. JVM common VAD/LID were actual
embedded consumer resources; both ASR weights local. Native uses all local
sources. Each new store held four verified content blobs totaling 93,423,173
bytes (one VAD, one LID, two ASR), three independently bound descriptor revision
markers, and second installation with a throwing source succeeded without
calling it. Targeted ModelStoreTest 9/9 JVM and 9/9 Native, including graph
conflict, shared revision rebinding, missing dependencies, failure/retry,
actual content sharing and corruption rejection. Native link emitted existing
stdlib per-file cache warnings but completed and executed successfully.
No other platform runtime or model distribution inferred.
