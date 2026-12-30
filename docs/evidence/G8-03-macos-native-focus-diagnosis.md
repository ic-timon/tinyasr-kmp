# G8-03 Native foreground interruption diagnosis (partial #21)

## Actual reported results and evidence boundary

After separate owner authorization, Timon manually clicked Start in the
independently reviewed Native app from f17add3266c9c48fa025247501a3acfdfbc389b2
(merged #75). Root later read actual visible result:

    Native no successful capture. Terminal Aborted(reason=HostInactive), release Released. Aggregate discarded.

The same authorized JVM validation sequence returned a successful
aggregate 80043 canonical 16 kHz frames and release; the observed Native
attempt did not complete successfully. Timon reported that it seemed not
to work. A later screen read did not observe live focus transitions,
permissions, physical indicator, input data or driver callback timing.
No raw audio was retained or requested. The earlier C 239616@48k
aggregate belongs to its own separately authorized attempt. None of
these grants authorize another capture or permission inquiry.

## Audit and remaining unknowns

No demonstrated Native-specific capture defect from the existing source
or synthetic tests. Do not represent this as fixing the actual physical
failure.

- JVM and Native share the exact AppKit Start/permission gate:
  unresolved permission callback only enters Ready; fresh active Start
  arms capture; already granted may use same active Start. The Native
  AppKit UI runs on main thread, static Kotlin callback on GCD worker;
  JVM embeds runtime on GCD worker. Both delegate actual capture and
  terminal commit to the same common ForegroundValidationTask,
  MacCaptureBackend and G8-01/02 pipeline.
- After Start, an AppKit applicationDidResignActive notification changes
  the same atomic gate and latches HostInactive. Restoring focus cannot
  clear cancellation. Both native/JVM host cached and observe/admit
  functions consume this state; permission revocation has its own
  reason, ordinary driver/route/mute failures different native reasons.
  The real Native task's cached host StateFlow represents the C gate,
  not arbitrary device/permission state. HostInactive is consistent
  with the host gate, not proof of the OS cause of focus change.
- The exact visible Aborted outcome and Released status indicate the
  common scope assigned a microphone and settled release (as opposed
  to a pre-scope generic failure), but not how many samples had been
  captured or why the app lost foreground. Possible explanations
  include actual user/application focus switch, OS dialog/interruption,
  or a host activation event during setup/recording/release. No live
  trace distinguishes these, and there is no evidence to identify
  a particular event, assert a second permission dialog, or blame
  Kotlin Native hardware/backend. Do not weaken foreground safety,
  silently resume, or change TCC settings based on this result.

## Diagnostic-only improvement

The shared atomic admission gate retains optional coarse progress
markers: armed, prepare admitted, start admitted, driver start return,
stop/drain requested, release entered, release attempt settled. At
first latched AppKit loss of foreground, freeze the set of recorded
progress flags in the same atomic state as the existing cancellation
cause; report the **highest-ranked** progress marker.
There is no new admission authority, auto-start/auto-resume, permission
change or new OS query. Flags accumulate and are ranked by progress,
not event order: a lower-ranked stop/drain marker may be recorded after release entry, but the displayed
marker remains release entry. A marker is not a precise timestamp or
hardware state guarantee; it may lag real execution if focus changes
between actual event and recording the marker. In particular
"physical start admitted" does not assert that physical start succeeded,
and "release attempt settled" does not assert successful release.
The real terminal state and release receipt remain authoritative.

Native app displays this coarse observation with the existing terminal
reason and release status, explicit instruction to keep its window
active, and no automatic resume. If HostInactive is reported without
the AppKit focus-loss latch, say provenance unresolved rather than
fabricate an event. If another reason is primary, append the observed
focus milestone as context only. No app names, foreground window title,
timestamps, user activity recording or sensitive content. Normal
success aggregate unchanged; aborted attempts never display RMS/count.
Optional marker callback errors cannot alter actual capture or release.
JVM passes default no-op diagnostic callback; existing accepted public
contract and JVM result format unchanged.

Deterministic C gate tests cover all seven focus milestones, out-of-order
release-entry then stop/drain marker returning the higher-ranked release
entry, sticky after restore and after later release callbacks, genuine focus loss
before/after explicit start, pre-arm permission modal with no poisoned
new Start, explicit cancellation not misidentified as focus loss.
Shared task tests verify marker ordering and failure cannot prevent
actual release; focus latch after successful native start aborts with
HostInactive/Released, discards aggregate, exactly one close. Existing
G8-01 tests retain genuine focus loss after transfer and late release
terminal observation. No real hardware or permission invocation.

## Safe follow-up

Wait for independent exact-head review and separately explicit owner
authorization before any new attempt. User manually opens exact new
diagnostic Native app, clicks Start; if unresolved prompt appears,
chooses it themselves, returns to Ready, explicitly clicks Start again.
Keep the Native window active, do not switch to ChatGPT/other apps
during the roughly five-second target; wait for terminal text before
switching. If focus loss occurs, stop/cleanup, do not automatically
resume. Report only displayed aggregate/release or coarse terminal
milestone (or unresolved). If still failing with no focus latch, inspect
that safe diagnostic evidence before proposing a specific fix. No TCC
reset, permission manipulation, audio recording/upload, device
enumeration, new actual test now, or claim of macOS Native P4/P5.
#21 remains open for Native physical success, denial/revocation/
interruption/unplug, other OS/arch, independent consumers and release.

## Actual safe verification

Mac arm64 macOS 27.2.1 (26B131), pinned Xcode 27.2 (27B52)/clang21,
Kotlin Toolchain 0.15.0/Kotlin2.5.0, coroutines1.10.2, isolated
preexisting caches and exact upstream pin. Rebuilt isolated regular
Mac projection using mac-prepare.py and registered Toolchain, safe
scripts/test-project.py -p jvm -p macosArm64 with explicit
scratch JNI digest and isolated browser path/GC disabled (no browser
runtime): **186/186** (95 JVM, 91 Native), zero failures/skips/aborts.
Actual C normal and ASan+UBSan/TSan gate tests pass all seven milestone
cases, pre-arm modal, cancel and prior blocked permission barriers;
owner synthetic/guard checks pass. Prior C validation app rebuilt
byte-identically. Actual Native app built through native-host-prepare.py
and build-native-foreground.py; separate unbundled byte-identical
explicit no-device CLI executed real static invalid-token and synthetic
task through distinct C worker, PASS. App executable SHA-256
ce594d5091bbb45a05153d56253287d2498ccbe0fca6559c1bba7e7c4c26a181,
arm64, Info.plist/local ad-hoc signature verified. GUI never launched;
no permission query, mic/device action, or system settings/access.

### Independent review wording correction

Independent review confirmed flags are rank-ordered progress markers, not
chronological events. UI now explicitly says Highest recorded progress
marker. Deterministic out-of-order release-entry then drain marker test
returns release entry; late settled marker after focus cannot change it.
C actual normal/ASan/UBSan/TSan and previous inert owner/guard tests rerun
PASS. Kotlin source/tests unchanged from 186/186 evidence. Actual Native
app rebuilt with local plist/signature and separate exact unbundled CLI
worker smoke PASS; updated executable SHA-256
46caaddcc6365d4f62c8e6bb95660a406df662d4781decf615deacc5cc8c7a7c.
Prior diagnostic preview superseded. No real app launch or permissions.
