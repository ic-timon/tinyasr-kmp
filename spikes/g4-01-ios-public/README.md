# iOS ordinary public SDK link-only consumer

Actual public task API on iPhoneOS ARM64 and iPhoneSimulator ARM64,
including local ModelStore, detection, Auto and task context. The host
will supply private canonical paths, exact manifest/decoded model files,
and canonical PCM. No sample model, recording or permission path.

Use the activated SDK's pinned [local build/stage](../../docs/evidence/G4-01-ios-public.md).
Copy this module.yaml as app/module.yaml, Usage.kt as app/src/Usage.kt,
the pinned wrapper, and a scratch project.yaml containing
`modules: [app]`. With explicit private Maven repository pointing to
the seven-coordinate staged locator and isolated Kotlin/Native cache:

```sh
./kotlin build -m app -p iosArm64 -p iosSimulatorArm64 --build-dir=<scratch>
```

This actual ordinary source-free Amper library consumer compiles both
targets. Separately, the standard pinned Kotlin/Native compiler can link
ordinary public source into actual platform-distinct executables:

```sh
python3 spikes/g4-01-ios-public/link.py --repo <staged> \
  --cache <verified-isolated-Kotlin-cache> --konanc <pinned-konanc> \
  --output <new-scratch-output>
```

Set explicit existing Konan data/JDK, deny external network, and never
run the linked binaries on a simulator or physical device as part of this
proof. No friend/producer sources or runtime support assertion.
