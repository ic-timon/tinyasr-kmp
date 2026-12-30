# G8-03 follow-up: device-negative acceptance preparation

**Related to #21; partial, no new physical or permission tests.**
This runbook and additional device-free tests do not grant microphone
access, change privacy policy, certify P4/P5 or close the desktop gate.

## Existing actual evidence (separate from synthetic work)

The [issue #21 record](https://github.com/ic-timon/tinyasr-kmp/issues/21)
contains individually authorized, user-operated, previously reviewed
Mac ARM64 attempts on 2026-12-31:

| Exact prior app executable SHA256 | Actual observed result |
|---|---|
| C `83ba3f4aa6d83fc06276df2225bd5852ea8ce7468519ec098d897b4d2758763b` | Released, 239,616 native mono frames at 48 kHz, RMS 0.000428 |
| JVM `30548c6b3d7e3fc93d5d3f8e42da42ad507b2c284e96bc583834b7da4bf3bbe5` | Released, 80,043 canonical mono frames at 16 kHz, input 48 kHz / 1 channel, RMS 0.012417 |
| Native `1f1caece549f111c8aab91ce3f6de3c6ef2d54b23095c72e72e17acb72a99aee` | Aborted(HostInactive), Released, aggregate discarded |
| Native diagnostic `46caaddcc6365d4f62c8e6bb95660a406df662d4781decf615deacc5cc8c7a7c` | Released, raw 239,616 → canonical 79,872 frames, 48 kHz / 1 channel input, RMS 0.0026936468713550346 |

The earlier first-permission feedback and Native HostInactive occurrence
remain real observations; their precise native/host causes were **not**
observed. A later successful attempt does not prove root cause or
complete negative-path acceptance. See previous
[first permission](G8-03-macos-first-permission.md),
[JVM](G8-03-macos-jvm-foreground.md),
[Native](G8-03-macos-native-foreground.md) and
[diagnostic](G8-03-macos-native-focus-diagnosis.md) evidence.
Actual successful device runs have not tested the scenarios below.

## Non-hardware coverage audit

- `MacBackendTest`: actual common backend/fake-native ownership,
  typed Denied/Restricted/Unknown/NotDetermined and NotApplicable across
  a modal focus transition; grant needs a fresh Start; late callback
  ignored; explicit revoke/expiry and cancellation before transfer;
  release-latch and exactly-once cleanup.
- `test_foreground_admission.c`: exact atomic AppKit gate, barriers for
  focus/cancel winning blocked prepare/start permission read, no late
  native admission, first modal grant→Ready and no capture, pre-start
  Stop is cancel, sticky first terminal across foreground return.
- `test_mac_capture.c`: exact native owner with inert driver, no OS
  query, simulated unhealthy driver disposal, fault/drain/close receipt
  and failed release, concurrent stop/close. New partial-read test
  consumes the first actual synthetic PCM frame, injects DeviceLost and observes it through status (driver observation
  occurs in status/stop, not raw read), requires zero next packet frames, exactly one release, sticky fault
  despite later Cancel, and rejects stale token re-start.
- `ForegroundValidationTaskTest`: prior full-task positive through
  real C ring/common 16 kHz resampler, refusal at prepare/start and
  focus loss after start. New test coverage exercises **user-visible**
  failure outputs through that same task: refused native prepare,
  real synthetic C-ring PCM read before injected DeviceLost,
  Interrupted, PrivacyMuted, PermissionRevoked or DriverError,
  close failure after drained native receipt, host latch at release
  settlement. No successful aggregate, no RMS, one attempt, expected
  typed fault and release receipt. An admitted failed prepare without a
  token is honestly "release not established", not "Released".
  These are synthetic driver/host events and are not observations of
  actual OS/device behavior.

## Minimal later human-operated foreground tests

Use the independent, existing one-attempt JVM and Native apps from
the freshly verified/signed build of the reviewed commit; C is
supplemental only. Verify executable hash, arm64 architecture, strict
app signature, Info.plist identity and usage description with the
existing build runbooks before opening. JVM also records its exact
audio JAR, local trusted JDK and explicit runtime. Do not use any
previous scratch bundle merely because its path still exists.
The existing identities are distinct:
`io.github.ictimon.tinyasr.jvm-foreground-validation` and
`io.github.ictimon.tinyasr.native-foreground-validation`.
Their current permission state must not be queried or changed by an
agent; previous successful attempts do not authorize another attempt.

For each attempt, ask the maintainer separately to opt in, specify the
single planned action, and let the maintainer personally click the
controls and respond to any OS prompt. App launch alone does not query
permission or initialize the device; only explicit Start does. If the
prompt appears, choose personally and return to Ready: grant never
automatically starts capture. For privacy, do not speak sensitive
material; no need for a particular sentence, and a quiet room is OK.
No raw PCM files, recording upload, playback or transcription. Typical
five-second target is not a hard deadline across blocked OS calls.
Wait for a terminal message rather than repeatedly pressing controls.
No auto-resume, no retry; close and separately authorize another
attempt if needed.

Recommended priority (each row one separately authorized attempt per
binding; a single result is not proof for both):

| Scenario | User action | Required evidence / do not count as pass |
|---|---|---|
| Already granted, normal | Explicit Start, remain foreground until terminal | Existing positive examples above; positive canonical frame count, finite aggregate RMS, input format, Released. Native count matches canonical resampler; silence alone is not a fault. No audio persistence. |
| Normal early stop | After capture visibly starts, one Stop and drain, remain foreground | Successful nonempty canonical aggregate if input actually arrived, release settled; no extra Start; shorter duration expected, no hard timing tolerance. If no frames or release unestablished, record incomplete, not successful. |
| Active cancel | After capture visibly starts, one Cancel and discard, wait | Explicit cancellation/no successful capture, ordinarily Released for acquired resource; **no RMS or successful frame aggregate**, no retry. If actual click hit preparation instead, record pre-start rather than active. |
| Genuine focus interruption | After capture visibly starts, intentionally switch to a neutral app once, return only after terminal/cleanup | No successful capture, HostInactive if host focus loss won, aggregate discarded, release settled; returning must not resume. Native highest recorded progress marker is a coarse milestone, not exact time/order. Do not claim active interruption when only a pre-arm prompt lost focus. |
| Close before/while running | User closes window once instead of Stop | Cancel/discard; capture owner cleanup before ordinary app termination. Window disappearance alone cannot prove actual release or absence of capture. Mark unresolved if no independent terminal evidence. |
| Unresolved permission: grant | On a separate known-unresolved test environment, Start → choose Grant → return to Ready; initially **do not** Start again | Ready text explicitly says no capture started; no automatic recording. A subsequent explicit Start is a separate choice in the same permission-prepared attempt, then normal result only if actual capture succeeds. |
| Unresolved permission: deny / cancel | Separate known-unresolved test environment, Start → decline or Cancel in user control; late grant callback must not activate | UI permission-not-granted/cancelled, No capture attempted, no aggregate/no new start. Current AppKit denial UI intentionally groups OS denial/restriction, typed distinction is proved by synthetic host seam only; do not infer a specific OS permission category from that message. |
| Restricted / unknown / unavailable | Only when encountered in a dedicated authorized test environment; no setting manipulation to manufacture it | Actual observed refusal/no capture or typed backend DeviceUnavailable; failed open is not automatically verified physical release. Record unresolved if cause is indistinguishable. |
| Actual revoke, privacy mute, route loss/unplug or driver interruption | Dedicated device/routing environment only, after separate user approval of any physical action; no privacy setting change for this runbook | First fault wins, no successful aggregate, no fallback/re-route/resume, release settled or explicitly failed/unestablished. Report actual observed event/terminal only; no auto retry. |

Start with early stop, active cancel and genuine focus interruption on
the existing approved apps when the owner is available. It is not
necessary to manufacture denied or revoked status on the daily-use
account. For actual first-permission grant/deny tests use an explicitly
approved clean dedicated test environment/account with unknown prior
permission; never reset TCC or alter existing app identities/settings.
Building a differently named unsigned or differently signed bundle
alone cannot guarantee a new prompt; therefore no new test bundle
created here. A future isolated test identity requires separate
review/authorization, fresh verification and a real user decision.
Device unavailability/privacy mute/unplug/revocation remain unverified
until naturally encountered or separately authorized.

## Minimal evidence receipt (one attempt)

Keep aggregate and protocol evidence only, with no raw PCM or private
device identifiers. Save only what the user actually observed:

- App kind (C/JVM/Native), exact reviewed commit, executable SHA256,
  signature verification result (JVM also JAR hash and pinned JDK),
  host OS/architecture and launch/attempt date.
- Planned scenario, actual user action and coarse visible phase
  (e.g. Ready, Preparing, Capturing, Stop requested, terminal); permission
  state only as explicitly volunteered by user, not inferred from prompt
  absence or read from settings.
- Exact terminal text, release status, whether aggregate displayed,
  Native coarse highest progress milestone if shown. Positive metrics
  only on success; no raw audio, file path of user recordings, serial,
  private conversation or system permission log.
- Did a return to foreground re-start? What was independently observed?
  If termination/no terminal/deferred release makes result inconclusive,
  mark incomplete rather than invent evidence; no repeated capture.
- Separate exact actual pass/fail/incomplete by target/scenario. No
  cross-target substitution, no P4/P5/release claim.

Windows/Linux other host/architecture, independent consumer packaging,
route/driver notification behavior, long-run real callback performance,
and actual permission/access/device negatives remain separate gates.

## Actual device-free verification of this follow-up

Mac ARM64 macOS 27.2.1 (26B131), Xcode 27.2 (27B52)/clang21, pinned
Temurin 21.0.12+8, Toolchain 0.15.0 / Kotlin 2.5.0, existing isolated
toolchain cache and verified five-file miniaudio 0.11.26 exact pin.
No new dependency downloads, app build/launch, permission/device
query, microphone use, settings, release, or binary committed.
Only test and document source changed.

Reproduce in new isolated scratch, using the existing pinned-tool
environment and an independently verified local no-device real JNI
artifact from the prior foreground build:

```sh
work="$(mktemp -d /tmp/tinyasr-g8-03-privacy.XXXXXX)"
upstream=/path/to/already-verified-pinned/miniaudio
python3 tinyasr-audio/desktop/verify-miniaudio.py "$upstream"
python3 tinyasr-audio/desktop/build-harness.py "$work/fake"
export TINYASR_DESKTOP_FAKE_LIBRARY="$work/fake/libtinyasr-capture-fake.dylib"
export TINYASR_DESKTOP_FAKE_SHA256="$(shasum -a 256 "$TINYASR_DESKTOP_FAKE_LIBRARY" | cut -d' ' -f1)"
# Existing reviewed #76 scratch JNI, copied byte-exact into the isolated
# workspace; its test entry calls only stale/invalid tokens, never prepare.
export TINYASR_MAC_CAPTURE_LIBRARY="$work/libtinyasr-mac-capture.dylib"
export TINYASR_MAC_CAPTURE_SHA256="$(shasum -a 256 "$TINYASR_MAC_CAPTURE_LIBRARY" | cut -d' ' -f1)"
python3 spikes/g8-03/mac-prepare.py "$work/project" "$upstream"
mkdir "$work/project/scripts"
cp scripts/test-project.py "$work/project/scripts/"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser" PLAYWRIGHT_SKIP_BROWSER_GC=1
(cd "$work/project" && ./kotlin build --build-dir="$work/build")
(cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build")
```

Actual isolated compile/link and tests: **194/194** (99 JVM including
4 core, 95 Kotlin/Native including core), zero reported skipped,
aborted or failed JVM tests, no Native failures. Four new shared
test methods on both targets; multiple injected fault subcases,
exactly-once closure and no RMS render call verified. Final test
source byte-identical to projected source. Both build/test exit 0;
existing Kotlin/Native debug cache linker warnings remain, not new
compile failures. The freshly built synthetic JNI digest was
`78dcd071b7e61fa7d7457418261aec262eb9fd88c29269ebda906d27c96bf34b`.
The reused byte-identical exact prior-review real Mac JNI digest was
`5b69c9d2b779a998ee7d0c0a07a470fcaef91bf231c8145f170c8012bd4d58cb`;
actual Native static cinterop rebuilt from exact verified source.
The synthetic tests do not exercise physical driver calls.

Actual C owner and AppKit admission gate tests, each standalone:
normal, ASan+UBSan and TSan all PASS; synthetic ring build-harness
normal and ASan+UBSan PASS. No device frameworks linked to inert
owner/gate executables. Commands (repeat with
`-fsanitize=address,undefined -g` or `-fsanitize=thread -g`,
run with halt_on_error=1):

```sh
c=tinyasr-audio/desktop/c
h=tinyasr-audio/desktop/host
xcrun clang -arch arm64 -std=c11 -O2 -Wall -Wextra -Werror -I"$c" \
    "$c/test_mac_capture.c" "$c/mac_capture.c" "$c/capture_bridge.c" -pthread -o "$work/owner"
xcrun clang -arch arm64 -std=c11 -O2 -Wall -Wextra -Werror -I"$h" -I"$c" \
    "$h/test_foreground_admission.c" -pthread -o "$work/gate"
"$work/owner"
"$work/gate"
```

No claim of real fault injection, actual OS permission denial or
revocation, true driver mute/unplug, physical release in blocked driver
conditions, source-specific hardware timing, or any new platform
support.
