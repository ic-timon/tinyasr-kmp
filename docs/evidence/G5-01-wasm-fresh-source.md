# G5-01 actual fresh stable Wasm / browser proof (Related #30)

This extends [the earlier candidate evidence](G5-01-wasm-candidate.md).
The previously unavailable wasm32 target was acquired; the source and
fresh-browser API gate now execute. **The cross-root byte reproducibility
gate is still open.** No trusted new artifact digest or SDK distribution.

## Pinned target provisioned privately

Mac ARM64 macOS27.2.1 (26B131), Rust1.98.0 (88d9e12ae), Cargo1.98.0
(797e8a9bc), Node26.10.0, Kotlin Toolchain0.15.0, Python3.14.7.
Owner's bounded official development dependency approval covers only this
already locked small target component. Rechecked official exact
[archive](https://static.rust-lang.org/dist/2026-08-20/rust-std-1.98.0-wasm32-unknown-unknown.tar.xz)
HEAD200 Content-Length22,441,312 and
[official checksum](https://static.rust-lang.org/dist/2026-08-20/rust-std-1.98.0-wasm32-unknown-unknown.tar.xz.sha256)
`3bb537c09555b96020a38a3a8810c38908b194eff3c2cb6184a45dda5c6828de`.
Initial HTTPS transfer timed out at15,526,903 bytes; exact remaining
range request returned HTTP206, Content-Range
15,526,903–22,441,311/22,441,312 and remaining6,914,409 bytes.
Final file exactly22,441,312 bytes and SHA matched. No restart or
additional component fetched, no rustup/default/global installation.

Actual extraction used Python tarfile data filtering after the exact
size/hash check, selecting only the archive subtree
`rust-std-1.98.0-wasm32-unknown-unknown/rust-std-wasm32-unknown-unknown/lib/rustlib/wasm32-unknown-unknown`.
Checked all selected members were unique ordinary files/directories
and safe relative paths, extracted 54 target files (99,551,922 bytes)
to new scratch. Two separate APFS copies of the existing pinned
project-owned Rust toolchain, each originally missing the target,
received only this target subtree. Target inventory byte-identical,
original toolchain still lacks wasm32. No installer script run, other
targets or user caches changed. The existing target-component pin in
`wasm.lock.json` is unchanged.

## Actual source build and isolated browser

Earlier candidate mirrored upstream `CARGO_PROFILE_RELEASE_TRIM_PATHS=all`,
but actual pinned stable Cargo explicitly refused the unstable
`trim-paths` profile feature. Narrow fix removes that environment
setting, retains already declared four explicit source/work/toolchain
Rust path remaps + the existing embedded-path check and target SIMD128
flag, no nightly or version change. Cargo metadata graph remains
exactly the locked local crates, offline/locked/release.

With `TINYASR_RUST_TOOLCHAIN_DIR` pointing respectively to the two private
toolchain copies, actual commands (network denied) were:

```sh
python3 native-build/wasm-build.py prepare --source "$PINNED_UPSTREAM" --output "$SOURCE_A"
python3 native-build/wasm-build.py prepare --source "$PINNED_UPSTREAM" --output "$SOURCE_B"
python3 native-build/wasm-build.py build --source "$SOURCE_A" --output "$OUT_A"
# In a distinct scratch checkout with SOURCE_B staged as .wasm-input/source:
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" do nativeWasm -m tinyasr-kmp --build-dir="$OUT_B_BUILD"
```

Both fresh actual builds and Node contract validation succeeded; same
input key `1c43444294a76b794be7b94b8e68acbbd70555879d5b56cc9a128c5450fdbdc0`,
all input records exactly equal (54 target files), both bytes877,942,
but different exact output digests:

- Direct clone A: `b62d8b9f48b4c8548800c4321fef0ccf3509f3ce4854ef23a555645a2028a2df`
- Actual Toolchain task clone B: `73e64a0c870464d5b572f2b38cd2dbe636e0b7524a48883b17f192d4616c7a78`

Both had real SIMD128 disassembly, no parsed atomic/relaxed SIMD
instructions or local checked path byte sequences, exact import
`env.now` only, 44 function exports + memory, ABI10, unshared memory,
aligned allocation/write/free. Both actual Node ABI receipts equal.

Fresh direct A also **actually instantiated in the browser**:
```sh
python3 spikes/g5-01-wasm/check-browser.py --wasm "$OUT_A/tinyasr.wasm" \
  --sha256 b62d8b9f48b4c8548800c4321fef0ccf3509f3ce4854ef23a555645a2028a2df \
  --browser-root "$EXISTING_PINNED_PRIVATE_HEADLESS_SHELL" --work "$NEW_PRIVATE_WORK"
```
Verified previously acquired headless-shell revision1248 tree
SHA256 `80fa217403ab5b7142461758ad9d7ecfd5cca3ac0bbe5aba1f02a1bf2ebe6220`,
new scratch cache/profile/home/tmp only, explicit
`PLAYWRIGHT_BROWSERS_PATH` and `PLAYWRIGHT_SKIP_BROWSER_GC=1`, external
network-denied child local page, no user browser/profile/default cache.
Actual browser result exactly matched fresh Node receipt (ABI10,
env.now, 45 exports including memory, unshared memory, allocation PASS).
No model, audio/recognition, Worker, cross-platform browser matrix.

## Reproducibility blocker and scope boundary

A/B exact byte comparison showed 27,969 differing byte positions,
including function/table/code/name sections; data/producers/target
features sections identical. Own tinyasr function mangled crate
disambiguator differs. A single bounded attempt to pass remaps via
scratch-only Rustc wrapper rather than Cargo-visible flags still
produced different same-key bytes (both validated locally, one fresh
browser smoke PASS); reverted it rather than add complexity or assert
a causal fix. Retained builder is exactly the stable A/B builder.
Actual `--verify-only` refused clone A with
`unattested Wasm key; strict verify-only requires reviewed bytes`;
two existing mnemonic regression tests pass. Empty Wasm trust table,
host and native/iOS trust domains unchanged. **No attestation added**.

For subsequent controlled Web integration, use an explicitly pinned
verified upstream prebuilt as an exploratory local asset or a freshly
built locally verified non-release candidate, always distinguish exact
provenance and keep strict packaging/release reproducibility gate.
#30 remains open until actual independently reproducible output and
strict attestation verification are demonstrated. This is not browser
inference, Worker implementation, model distribution or SDK release.
