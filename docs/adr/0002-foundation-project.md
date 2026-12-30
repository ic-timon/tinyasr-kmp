# ADR-0002: Minimal executable foundation and project license

- Status: Accepted implementation direction (owner approved Apache-2.0
  for original SDK code, 2026-12-30). G0-05 independent review required.
- Related issue: #5.
- Context: G0-02 source/license pin, G0-03 host-local executable packaging
  feasibility, G0-04 offline fixture/model metadata. Before freezing the
  recognition API, the project needs a real build surface rather than a
  collection of empty planned modules.
- Decision: keep one KMP library and one local Toolchain build plugin in
  the main project. Declare only locally verified compile targets (jvm,
  android, macosArm64, wasmJs); use internal bootstrap contract/tests to
  exercise actual common and target-specific fragments. No publication
  repositories enabled; no SDK coordinates frozen. The optional audio
  module, native bridges, platform loader, worker, and real public API
  follow their respective tickets.
- Build: generated official Kotlin Toolchain 0.15.0 wrappers pinned by
  archive SHA-256; exact wrapper digests and observed host tools in
  toolchain.lock.json. Use the standalone manager; the Gradle consumer
  fixture remains outside the main project. Follow ADR-0001 for future
  pre-publication adapters, do not wire fixture-specific names/artifacts
  into a real production module.
- License: original project code Apache-2.0. JetBrains generated wrapper,
  upstream source/model inputs, and FLEURS/FLORES fixture files retain
  their separate terms and attribution; see NOTICE and third-party
  inventory. This decision does not authorize distribution of model
  weights or release artifacts.
- Consequences: actual compile and selected local tests establish only
  infrastructure, not recognition or device support. No stable capability
  claims until corresponding P4/P5 evidence. G4/G6 cross-host release
  requirements #37/#39/#40/#41 remain mandatory.
- Verification: official wrapper checksum check, executable local plugin
  task, fresh main project build/test, offline fixture scripts and
  independent review of evidence G0-05.
