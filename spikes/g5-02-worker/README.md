# Actual browser Worker transport smoke (Related #33)

Runs only the approved explicit **upstream pinned prebuilt** Wasm bytes,
not a fresh-source/release assertion. Model, PCM and browser inputs are
existing project-owned pinned local files. The launcher verifies exact
sizes/SHA256 and browser tree, clones the already verified
headless-shell revision1248 into a disposable scratch cache, copies
only the explicit local assets and JS modules, and starts an allowlisted
127.0.0.1 ephemeral-port server (no directory listing or external fetch).
Browser/CDP is over inherited private pipes; external network denied by
outer seatbelt, loopback only; same-origin CSP, no user browser/profile,
default browser cache, device or mic. Nested seatbelt refused, so the
child inherits exactly the outer external-network-denied rule with
disposable profile and the pinned known headless-shell executable.
Explicit PLAYWRIGHT_BROWSERS_PATH and PLAYWRIGHT_SKIP_BROWSER_GC=1.
No browser install/download.

```sh
python3 spikes/g5-02-worker/check.py --wasm "$VERIFIED_UPSTREAM_WASM" \
  --fixtures "$EXISTING_PUBLIC_FIXTURES" \
  --browser-root "$EXISTING_VERIFIED_PRIVATE_HEADLESS_SHELL" \
  --work "$NEW_PRIVATE_SCRATCH"
```

See [transport scope](../../tinyasr-web/README.md). The test uses actual
English PCM from the existing FLEURS fixture (see
[attribution](../../tests/fixtures/NOTICE.md)), actual pinned decoded
Latin ASR/VAD, one Worker instance for FILE and LIVE, no ASR quality
matrix. It verifies real model info, ordered by-call request/response,
actual timed native packets, finish and file drain until null, PCM
copy vs ownership transfer, main-thread interval continues during
Worker inference, ordinary invalid hash/PCM/handle/state errors
without poisoning valid Worker reuse, ten total model/task handles
enforced before further model hashing or task creation, FILE push and
finish rejected until next-to-null drain (then unlimited valid repeated
chunks), child-before-parent, cooperative
cancel, repeat close, immediate hard termination of a pending init,
separate actual Worker startup failure and silent Worker timeout.
Hard termination is not a cooperative stop of an admitted native call.
The inert separate startup/silent Workers are not inference models or
synthetic TinyASR traps. No native trap induced, no device or live mic.
