# G2-06 dedicated physical ARM64 handset: operator approval gate

**Preparation only. No phone access has been approved or performed by
this change.** The existing emulator runners are intentionally not
physical-device runners; do not bypass their loopback, PID, AVD or USB
guards. This runbook and offline checker are not an executable device
collector. The latter has no subprocess/adb invocation. Its injected
read-only guard is tested only with fake adb. A future real adapter and
its exact permissions must be independently reviewed before use.

## Before scheduling an actual test

1. Owner explicitly identifies a dedicated, expendable ARM64 **test
   handset**, not a daily-use phone, and approves this one test:
   install the exact debug APK, transfer the six pinned public model
   inputs and public PCM/reference only, run both modes plus lifecycle,
   run the exact direct-C diagnostic, retrieve only the test traces,
   then remove only the confirmed test-owned resources. No microphone,
   recordings, personal files, broad log dumps, root, system changes,
   permission automation, network upload, user-account access or other
   app operations. Ask before any USB/debugging setting change. Do not
   accept an authorization meant for an emulator or a different phone.
2. Use one dedicated isolated host session, scratch Android user/home,
   fresh non-default loopback adb server and independently checked PID
   owning that listener. Disable automatic mDNS/emulator discovery;
   USB transport is a separate permission granted by the operator for
   the dedicated handset only. Physically disconnect all other phones
   and do not use the default adb server, `adb devices`, wireless adb,
   global server cleanup or any auto-discovery. If exact USB serial,
   unique transport ID and listener ownership cannot be established
   without broad inventory, stop; do not guess or fall back to another
   selector. Never print or commit the real serial.
3. Fresh scratch input stage: verify actual final #18 Maven repository
   SHA256SUMS, use the exact AAR, compile V2 friend harness, assemble
   offline with the isolated AGP cache, verify both ABI JNI bytes and
   16 KiB alignment, inspect APK signing/manifest and confirm no
   requested permissions, model/audio payload, JVM runtime or test
   hooks. The exact direct-C V2 binary must be linked separately with
   the verified ARM64 Android archive, not the historical V1 binary;
   confirm ELF AArch64/PIE, 16 KiB PT_LOAD and digest. Follow README
   and [strict-schedule evidence](../../docs/evidence/G2-06-strict-schedule.md).
   No SDK release, global cache or publication.
4. The offline local input checker may be run with **placeholder**
   identity values before any real handset is attached. It checks
   digest equality against independently recorded APK/C SHA values
   and all fixed decoded model, PCM, reference and derived-repeat
   digests. It does **not** verify APK signature/ELF or device identity,
   so do those separate checks first. On the real operator-approved
   run, replace placeholders with previously verified target values.
   Example (this command itself has no device access):

   ```
   python3 spikes/g2-06-android-runtime/physical_preflight.py \
      --apk "$apk" --apk-sha "$verified_apk_sha" \
      --binary "$arm64_c" --binary-sha "$verified_binary_sha" \
      --smoke "$work/smoke" --reference "$work/reference" \
      --serial OFFLINE_PLACEHOLDER --transport 1 --port 15040 \
      --server-pid 99 --nonce 0123456789abcdef0123456789abcdef \
      --dedicated-test
   ```

   The flag is an explicit declaration for dry-run only, **not** owner
   approval or permission to access hardware. For any future actual
   run choose a fresh random 32-hex nonce. Do not use the example.

## Prospective scoped host/device sequence (not yet executable)

The following is a review checklist and command shapes, not a shell
script to run without separate approval. Record success/error and
retain a private scratch transcript for independent review. No broad
inventory, no raw device IDs in public evidence.

- Create a selector prefix `adb -H 127.0.0.1 -P <owned-port> -t <verified-transport-id>`
  (not `-s` fallback or default server). Bind the transport ID to the
  exact independently verified USB serial via `get-serialno` and
  `get-devpath` on **that selector only**. Recheck listener PID,
  USB serial/transport, `get-state` = device, `getprop sys.boot_completed`
  = 1, `getprop ro.kernel.qemu` = 0/empty, `getprop ro.product.cpu.abi`
  = arm64-v8a, SDK >=23 and `getconf PAGE_SIZE` = actual 4096/16384.
  Record actual values (redact real serial from shared report). Verify
  user 0 is the intentional test user on the dedicated handset. Do
  not use a multi-user/work-profile handset or infer absence for
  other users. Fail closed on ambiguous result; never reselect.
- Before transfer or install, recheck these identity/geometry
  conditions; repeat before each admission, retrieval and cleanup.
  Server ownership must be proved explicitly before and after every
  scoped read, including the last serial check. Any failed, ambiguous
  or interrupted identity/server/geometry read latches terminal loss
  for the entire run: no further automatic admission or cleanup even
  if the apparent target later returns. Require manual review and a
  new independently authorized run, not reconnect/retry.
  A package-only filtered query (`cmd package list packages --user 0 -u spike.runtime`)
  must succeed and return empty, not merely fail. Refuse any returned
  match or unknown result; no replacement, reinstall, clear-data,
  reinstall with `-r`, or existing directory use. Exact nonce
  directory `/data/local/tmp/tinyasr-g2-06-physical-<nonce>` must be
  absent (including symlink) under the expected writable parent.
  Require successful exclusive creation, never `mkdir -p` on
  the staging root. Record exact ownership after each success; if
  interrupted or uncertain, stop further admissions and require operator
  review. Preflight absence uncertainty also terminates the attempt.
- Install only the independently verified debug APK into user 0 on
  that one test phone after the absence check. Do not request grant-all
  or replace an existing app. A future collector must prove it did not
  replace another installation and must verify installed base APK
  identity against the exact approved APK/certificate before recording
  ownership, not infer it from a stale success message. If the target
  or package identity changes, stop. Transfer only the pinned files
  into this newly installed debug app's `files/smoke/` via `run-as
  spike.runtime`: fixed `models-粵語🙂/`, `pcm/`, `reference/`
  paths. Check each exact SHA on the device and all local inputs, with
  the app's own verification before opening JNI. No shared external
  storage. The derived repeat must match the pinned SHA in both modes.
- Start only `spike.runtime/.RuntimeActivity`; have the human perform
  the three foreground/background transitions on this dedicated phone
  when the app reports `LIFECYCLE_READY_STOP n`. Confirm
  `BACKGROUND_CLOSED n`, then explicit reopen and
  `FOREGROUND_REOPENED n`. No generic input injection or indefinite
  background execution, no retry against another phone. A strict
  reference mismatch is allowed to be **recorded**, not ignored: require
  `ALL_PHASES_COMPLETE mismatchCount=...` and preserve explicit FAIL or
  PASS from the real app. A failed/interrupted phase does not become
  a successful run merely because a trace exists.
- Retrieve only app-private `runtime-report.txt`, `raw-events.jsonl`,
  `raw-schedule-v2.jsonl` using the bound selector and `run-as spike.runtime cat files/<fixed-name>`.
  Save raw bytes without text decoding/rewrite, exit status, stderr,
  and exact SHA; on interruption/error preserve a `.retrieval-error`
  marker, never seal the partial file. No general or PID logcat needed.
- For direct C, use the same device/geometry/selector and the exact
  owned nonce directory. Transfer only fixed approved files:
  `reference` (verified ARM64 V2 ELF), six decoded models, en/zh/yue/
  silence/en-repeat PCM; verify destination SHA for every file before
  executing. Use V2 reader invocation from README with the exact
  fixture argument, en, zh, yue, silence, en-repeat order, both modes
  on each case, fixed language/model mapping, VAD/LID/TinyPar and
  canonical 1600-frame schedule. Record each command exit, byte-exact
  stdout, stderr, device/input/artifact hashes. Do not concatenate any
  failed or interrupted retrieval; retain local trace failure marker.
  Recheck identity at each phase; a disconnection is a hard stop,
  no automatic reconnect/retry.
- At cleanup review the exact identity again; if the run exclusively
  created and verified the package, stop only that app and uninstall
  only that confirmed exact test package. If the directory was
  exclusively created and still confirmed ours, delete only the
  fixed file allowlist the run wrote (not recursive removal), then
  remove the empty exact nonce directory. If there are unknown files,
  symlink, wrong owner, failed create/installation or uncertain action
  outcome, do not delete that resource; record manual review. A
  previously confirmed independent resource may still have a cleanup
  *intention* only under stable identity, but never after terminal
  identity/geometry/server/probe loss. Record pending manual review
  on the dedicated handset. Never blindly uninstall a
  pre-existing package, remove parent paths, force-delete unknown data
  or target another device. Shut down only the independently verified
  private host server started for this run; do not kill the default
  server or change settings.

## Evidence and acceptance

Use `strict_compare.read_trace`/full schedule validation
(`physical_preflight.checked_trace` merely wraps it) to reject missing,
extra, reordered, malformed/null and interrupted traces. A complete
schedule is not proof of actual execution. Do not generate or label
observed manifests from a fake or an unverified target. Seal only
measured verified input bytes, actual distinct run IDs and same
verified physical device identity, APK/executable hashes, actual
architecture and page size. Keep exact strict comparison against a
separate new actual Mac V2 direct C run, preserve full same-device
JNI vs direct C result and cross-host mismatch receipt. Retain other
LID, lifecycle, memory/RTF and release evidence per issue; no policy
or tolerance change, no physical runtime claim yet.

Actual physical arm64 and real x86_64 emulator remain separate
required gates. x86_64 needs an approved supported x86 host, isolated
compatible accelerator and installed image, pinned stage/runtime/
fixture access, actual execution; a compiled x86 library/APK is not
runtime evidence. No new CI dispatch, hosted artifact upload or model
distribution in this preparation. The previously observed ARM64
emulator and strict cross-host mismatch remain as recorded.
