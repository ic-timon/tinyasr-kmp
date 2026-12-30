# G8-01 proposal spike (not production)

See [the candidate contract](../../docs/audio-contract-proposal.md) and
[actual host evidence](../../docs/evidence/G8-01.md). This graph remains
outside the production project. It copies the exact accepted G1-02 contract;
its recognition methods are compile-only placeholders. The capture lifecycle
has only an injected fake backend. Nothing here queries, requests or accesses
a microphone/device. No model or audio file is required.

Use the pinned project Kotlin Toolchain 0.15.0 wrapper, Kotlin 2.5.0, JDK21,
and a separately isolated toolchain/cache environment as described in G0-05.
From the repository root:

```sh
work="$(mktemp -d)"
python3 spikes/g8-01/prepare.py "$work/project"
mkdir "$work/project/scripts"
cp scripts/test-project.py "$work/project/scripts/"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser"
export PLAYWRIGHT_SKIP_BROWSER_GC=1
(cd "$work/project" && ./kotlin build --build-dir="$work/build")
(cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build")

python3 spikes/g8-01/prepare.py --core-only "$work/core-project"
(cd "$work/core-project" && ./kotlin build --build-dir="$work/core-build")
```

Only the tested Mac arm64 host supports the macosArm64 run above; no
platform capture adapter or physical test is present. Never invoke browser
runtime or a bare all-platform test for this spike. The separate
`--core-only` graph deliberately has no audio dependency at all.


For the subsequent actual common data-plane proof, use
`prepare.py --data-plane --all-targets` as documented in
[optional audio source](../../tinyasr-audio/README.md). The default graph
above remains the original G8-01 proof.
