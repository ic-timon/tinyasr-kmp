# Finite SDK readiness smoke (Mac JVM / Native)

Use [G3-04 local artifact staging](../g3-04-auto/README.md) with the
actual public SDK JAR/KLIB. Copy its independent consumer project,
platform module and PCM helper; replace Main.kt with this file. Build
the source-free app with the matching Amper target and existing isolated
toolchain/cache, then run the actual app process (not the build) with
`/usr/bin/time -l` under external network denial.

JVM: use the generated app JAR and resolved public SDK/runtime JAR
classpath, main `MainKt`; Native: generated app.kexe. Both take a new
physically resolved empty local model store and the existing pinned
fixture root. No additional speech corpus, model downloads or devices.
See [actual evidence](../../docs/evidence/G3-06-sdk-smoke.md).

The test is a short repeatable SDK regression, not ASR quality evaluation.
It checks same-mode repeated results, legal odd PCM chunks and tail,
short/long synthetic silence, two overlapping tasks/cancellation and
reuse/close/reopen. Report one actual first/reused/reopened elapsed
observation and maximum RSS only; no performance thresholds, cold
OS-cache guarantee or leak-free endurance claim.
