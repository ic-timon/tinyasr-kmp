# Hosted Mac ARM64 JVM development prototype — not validated yet

Related #20. This deliberately separate source-only prototype would use
the same exact already-admitted standard public runner xcode-27/Xcode27.2
and fixed Rust/JDK/Python/Kotlin Toolchain inputs as the strict lane, but
create a *fresh, observed development candidate* only. No existing caller
archive admitted, no committed attestation learned from its adjacent
manifest, no change to the actual verify-only native producer or trust
table. The native builder verifies its own fresh isolated compilation;
the dev link rechecks actual inputs/shape/export/ABI and uses the real
production JNI bridge, exact Mach-O arm64 architecture, 12 export names,
system dependency closure, linker-generated local ad-hoc signature
integrity, and unchanged production same-JAR runtime loader. The
private development coordinate is
`org.tinyasr.macoscheck:tinyasr-kmp:0.0.1-development`, never a public
artifact or an alpha candidate. No signing credential, release,
persistent Actions cache or artifact/model upload. The ordinary consumer
would use only the existing pinned public English and VAD assets and
English PCM for one finite FILE/LIVE/close, no broad ASR matrix.

**No actual hosted execution evidence exists for this prototype.**
The one approved standard runner request
[53122421567](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53122421567)
at exact test head `e645d1de6b4cc580498eadd97683675230094304` was
queued at 2027-01-01 09:57:41Z and canceled at 10:07:56Z (over 10 minutes,
zero allocated steps). It did not run setup, build, link or infer.
The temporary exact test branch push trigger is removed; final
proposed workflow is explicit public-main dispatch only if independently
reviewed and actually validated. One inert model-free JAR guard test
passed locally; that is not host/runtime verification. No new tool or
model assets were fetched by the canceled job.

Existing strict hosted main run
[53121484562](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53121484562)
was a separate actual standard runner allocation with strict verify-only
archive key failure (not a signed/trusted artifact, no inference).
The owner-approved local Mac acceptance remains the actual baseline.
The strict hosted archive gate and #20 remain OPEN. Do not merge
this unexecuted prototype as runtime evidence; obtain the real
standard runner and independent review before that decision.
