# G5-01 Wasm build candidate / upstream browser proof (Related #30)

Mac ARM64 macOS27.2.1 (26B131), Rust1.98.0 pinned existing isolated
toolchain, Node26.10.0, Toolchain0.15.0. Existing G2 native builder,
toolchain lock, attestation and iOS candidate inputs unchanged.
No new dependencies, model, browser installation, microphone or
external publication.

Separate opt-in `nativeWasm` builder domain uses pinned web/wasm crate
plus existing root source and generated locked Cargo graph. Prepare
actual source with `python3 native-build/wasm-build.py prepare --source
<pinned-checkout> --output <new-scratch>`; verified exact web source,
Cargo.lock and no prebuilt Wasm/models. Actual mutated web source
rejected. Prepared future stable Rust single-thread wasm32-unknown-unknown
build uses upstream `+simd128`, release/offline/locked, isolated Cargo,
path remapping and exact dependency graph; no relaxed SIMD, threads,
WASI, Emscripten or extra crate. Fresh candidate hash/manifest validation
and strict reviewed-digest verify-only design, separate empty attestation
table. Fresh candidate compile **not yet executed**, no trust claim.

Actual direct build and independent Amper opt-in `./kotlin do nativeWasm
-m tinyasr-kmp` ran network-denied, compiled build plugin, then failed
closed before Cargo output: missing pinned Rust wasm32-unknown-unknown
target. No output .wasm. No default task/resource injection changed.
Both already installed isolated Rust target and exact installed host
target inventory lack wasm32. Official pinned Rust channel metadata:
`https://static.rust-lang.org/dist/2026-08-20/rust-std-1.98.0-wasm32-unknown-unknown.tar.xz`,
SHA256 `3bb537c09555b96020a38a3a8810c38908b194eff3c2cb6184a45dda5c6828de`;
metadata HEAD200, Content-Length **22,441,312** bytes. No component
downloaded/installed. Separate user target provisioning approval needed.

## Actual upstream artifact ABI smoke (not fresh build)

Existing authorized pinned sparse source's `web/tinyasr.wasm` exactly
885,977 bytes, SHA256
`feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7`
as upstream.lock. Copied to scratch solely for model-free ABI testing.
Isolated Rust LLVM objdump disassembles actual SIMD128 instructions,
not merely a flag/byte pattern. Actual
`node spikes/g5-01-wasm/check-node.mjs <explicit-verified-wasm>` and
`check-browser.py --wasm <explicit-verified-wasm> --sha256 <above>
--browser-root <previously-verified-scratch-revision> --work <new-scratch>`
both passed exact same receipt: import env.now only, 44 function
exports + memory (exact allowlist in abi.js), actual API10, unshared
linear memory and aligned allocation/write/free. No ASR inference,
weights or protected/user recording. No Worker/API implementation yet.

Browser used prior verified official headless-shell revision1248 tree
SHA256 `80fa217403ab5b7142461758ad9d7ecfd5cca3ac0bbe5aba1f02a1bf2ebe6220`,
new private scratch APFS clone and profile, explicit HOME/TMPDIR,
PLAYWRIGHT_BROWSERS_PATH and PLAYWRIGHT_SKIP_BROWSER_GC=1, no user
browser/profile/default cache. External sandbox denied all network.
First nested Chromium seatbelt initialization failed; only verified
local page containing verified Wasm then ran with disposable child
--no-sandbox under the same outer network-denied sandbox, no browser
settings changes. Actual local headless instance executed module and
reported same contract as Node; distinct from Node-only proof.

#30 remains partial: actual upstream browser ABI proof cannot substitute
fresh SDK build, no trusted new Wasm, no real browser recognition or
publication. Worker/data-plane/model cache and platform readiness remain
future gates.

Independent review correction: exact LLVM instruction-row mnemonics
are now checked before Node, rejecting atomic and relaxed SIMD forms
while requiring a real SIMD128 instruction. Symbol names/local
declarations do not count as instructions. Two deterministic parser
tests passed. Actual synthetic scratch copy of the pinned upstream module
appended a new no-arg/void type/function with unused body
`00 fe 03 00 0b` (zero locals, atomic.fence/reserved 0, end), retaining
all original exports/imports and Node ABI10; corrected validate rejected
`atomic.fence` before Node. Exact untouched upstream artifact still
passes actual SIMD/Node guard (45 exports); prior browser proof bytes
unchanged, no browser rerun or fresh-build claim.
