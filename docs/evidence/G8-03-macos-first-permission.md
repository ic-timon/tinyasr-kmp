# G8-03 macOS first permission handoff (partial #21)

## Actual C-only physical observation

Timon separately authorized one bounded foreground attempt and personally
clicked Start on the corrected C AppKit harness on 2026-12-31 about
01:20 UTC+8. The root verified the executable SHA-256
83ba3f4aa6d83fc06276df2225bd5852ea8ce7468519ec098d897b4d2758763b
and local bundle signature before launch. Timon confirmed the attempt
ended, and root read the actual UI: “Released. 239616 native mono frames,
48000 Hz / 1 source channels, RMS 0.000428. No raw data stored.”
239616 / 48000 = 4.992 seconds of admitted mono frames. This is aggregate
C-driver evidence for the observed second run, not proof of speech quality,
OS timestamps/gaps, complete first-run permission behavior, indicator
closure, denial/revoke/unplug, or JVM/Native physical success. No raw
audio, transcription, upload or stored artifact was requested or retained.
The independent reviewer did not reproduce this physical observation.
[Issue evidence](https://github.com/ic-timon/tinyasr-kmp/issues/21#issuecomment-8228855906).

At 01:22 UTC+8 Timon reported that first launch requested permission,
but the first attempt did not obtain real data; the successful capture
followed relaunch. No first-attempt logs/trace were available. The prior
AppKit authorization completion synchronously required NSApp.isActive and
armed/opened immediately on grant. A system permission dialogue can
temporarily leave the app inactive, or permissions may not be ready
for that immediate attempt. This is a concrete unsafe handoff in code,
a plausible cause of the observed behavior, **not a confirmed diagnosis**
of the actual first attempt.

## Correction: permission completion is not capture admission

No permission query on passive launch. Initial button Start is the explicit
action; if already granted and active, it can proceed on that one click
(after admission rechecks). If unresolved, user sees system prompt;
completion only sets a one-shot permission Ready state. Even if the app
loses focus and is subsequently granted, callback never arms, opens or
starts capture. UI displays Ready and asks user to return and click Start
again. No relaunch, no automatic retry, no settings change, no automatic
resume/background recording. This extra click is only needed on the
prompt path (or when foreground cannot be proven for the original action).
The fresh foreground Start must still recheck current permission and win
existing Prepare/Start CAS. Deny/restrict/cancel never transitions to Ready;
duplicate/late callbacks are ignored; actual focus loss after recording
admission remains terminal. Cancel while native work is already admitted
still settles late resources on return; no hard OS driver-time guarantee.

AppKit state is serialized on main dispatcher; helper atomic permission
phase prevents any raw gate caller from arming before Ready. Tests use
the exact C gate with fake focus/grant/deny/cancel, not AVFoundation.
The common Kotlin MacForegroundPermission seam is a host-serialized
permission/action coordinator with cached StateFlow; its host delegate
does not query an OS and never turns a permission result into an implicit
capture. Tests exercise actual MacCaptureBackend with inert injected
native calls; no physical test or public API change. Actual JVM/Native
GUI and process-identity permission adapters remain a separate follow-on.

Platform handoff guidance, not implemented platform support:

- Android: Activity/Fragment permission result is access observation;
  unresolved system prompt path returns UI Ready, then explicit active
  Start; Activity lifecycle rejects background/revoked/destroyed hosts.
  Foreground service policy remains separate.
- iOS/macOS: host usage description/TCC modal grant is not recording
  authorization; active host explicit Start, no capture after late callback
  or interruption. iOS audio-session preparation remains separate.
- Windows: packaged/unpackaged access may prompt during preparation;
  host must handle late result and explicit foreground admission without
  assuming permission Boolean is sufficient.
- Web: browser user activation/secure context/Permissions Policy and
  getUserMedia negotiation differ. If permission result supplies a live
  stream, own it during authorized preparation or release immediately on
  cancellation; no silent retention across a new gesture. Concrete Web
  design remains later; don't impose universal double-click.
- Linux: portal/session or audio-server response is preparation not
  durable grant; host lifecycle/permission remains explicit.

## Safe verification

Mac arm64 macOS 27.2.1 (26B131), Xcode 27.2 (27B52) Apple clang 21,
JDK21 Temurin, Kotlin Toolchain 0.15.0/Kotlin 2.5.0, same miniaudio
0.11.26 MIT-0 pinned source and private device-write guard; no new
dependency, OS access, permission reset or settings modification.
Build in isolated scratch using previous documented workflow:

    python3 tinyasr-audio/desktop/build-mac-foreground.py "$work/artifacts" "$work/upstream"
    python3 spikes/g8-03/mac-prepare.py "$work/project" "$work/upstream"
    # set explicit scratch fake and real JNI library + expected SHA, copied test-project.py,
    # isolated cache and PLAYWRIGHT_BROWSERS_PATH + PLAYWRIGHT_SKIP_BROWSER_GC=1.
    (cd "$work/project" && ./kotlin build --build-dir="$work/build")
    (cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build")

Exact C gate tests passed normal and ASan/UBSan/TSan with modal
deactivation, grant while inactive, explicit foreground Start after return,
denial/cancel/late duplicate, genuine focus loss after arming, and prior
blocked permission race barriers. Existing C synthetic owner normal and
ASan/UBSan and exact pinned no-device-write helper pass. Real JNI/native
projection compiled, actual synthetic suites JVM 86 (82 audio+4 core),
Native 85 (81 audio+4 core), **171/171**, zero fail/skip. Tests verify
no native prepare without explicit Start even after grant and focus restore,
actual synthetic common drain after explicit Start, denial/late grant
after cancellation and sticky real focus loss. Actual real JNI binary
unchanged SHA-256 5b69c9d2b779a998ee7d0c0a07a470fcaef91bf231c8145f170c8012bd4d58cb.
Corrected AppKit executable SHA-256
5ad847fd805afc4ffbfe46961d0653ba09c41de5f38f61cd1b2333cfb7d66838;
local ad-hoc signature and Info.plist verified. App never launched.
Only Timon's separately authorized prior C attempt was performed;
no new microphone permission query, prompt, device access, recording,
system settings, release or browser runtime. Fresh actual unresolved
permission test is not performed (would require separate owner-authorized
fresh identity; do not reset existing TCC). #21 stays open.

## Independent typed-rejection correction

[Reviewer HOLD](https://github.com/ic-timon/tinyasr-kmp/pull/73#issuecomment-8229019577)
found that permission result entries Denied, Restricted, Unknown and
NotDetermined preserved the observed permission but incorrectly rejected
as ScopeExpired. The host-policy seam now latches the corresponding
PermissionDenied, PermissionRestricted, PermissionUnknown and
PermissionUndetermined terminal reason at permission result, independent
of temporary modal focus. NotApplicable is unsupported as a permission
grant on macOS and conservatively maps to PermissionUnknown. The first
terminal reason persists across later cancellation, revoke and duplicate
grant callbacks; already granted without explicit Start still returns
ScopeExpired when foreground. Tests exercise the actual
MicrophoneHost.withAuthorization → MacCaptureBackend.prepare path for
each outcome in inactive and restored foreground states, preserving
both permission observation and typed reason, zero native prepare.
Existing Cancel and genuine focus-loss behavior unchanged. AppKit/C/JNI
source unchanged; exact prior application executable and JNI SHA
reverified, local signature verified, no launch. No OS or user permission
action.
Fresh actual JVM/Native build and safe synthetic tests **175/175** (JVM
84 audio +4 core; Native 83 audio +4 core), zero failures/skips/aborts.
Prior foreground tests and the exact C gate rerun passed.
