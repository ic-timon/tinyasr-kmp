# Single-thread SIMD Wasm candidate (G5-01)

Use the pinned upstream web/wasm source and explicit local toolchain,
not an embedded upstream prebuilt binary as SDK output. Opt-in:

    python3 native-build/wasm-build.py prepare --source <pinned-checkout>
    ./kotlin do nativeWasm -m tinyasr-kmp

Or explicit `wasm-build.py build --source <prepared> --output <new-dir>`.
Requires installed pinned Rust1.98.0 wasm32-unknown-unknown std. No
installation performed by builder. `--verify-only` requires reviewed
fresh archive digest; currently no attestation. Existing G2/iOS trust
domains and default SDK generated resources untouched. Worker/asset
packaging and actual inference remain separate.

For bounded local ABI check, use an explicitly supplied verified artifact:

    node spikes/g5-01-wasm/check-node.mjs <artifact.wasm>

Browser check accepts a verified existing project-owned Chromium
headless-shell revision1248 in scratch, never installs/uses a default
browser cache, and creates its own new profile and cache:

    python3 spikes/g5-01-wasm/check-browser.py --wasm <artifact.wasm> \
        --sha256 <verified-sha> --browser-root <private-scratch/headless-shell-revision-dir> \
        --work <new-scratch-dir>

The child is externally network-denied and loads only a local page
containing the verified Wasm. Exact import/export, ABI10, unshared memory
and allocation/free are checked; no recording, model or recognition.
Currently this passed on the pinned **upstream prebuilt** only, not on
fresh SDK output. See [evidence](../../docs/evidence/G5-01-wasm-candidate.md).
