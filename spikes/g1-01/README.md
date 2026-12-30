# G1-01 direct C reference smoke (macOS arm64)
This spike uses the verified pinned upstream static C ABI and the previously
licensed local fixtures. It is not the Kotlin SDK. No models/native binaries
or new audio files are committed. Run from repository root with existing
Rust 1.98.0/Clang and a local pinned source/model cache:

    python3 spikes/g1-01/run.py --source /path/to/pinned-source --models /path/to/pinned-HF-model-cache --output /new/scratch/dir
    python3 spikes/g1-01/check.py /new/scratch/dir

The runner verifies source commit/tree, every locked source-file SHA/size,
Cargo.lock and six compressed/decoded model SHA/size before building in
isolated scratch with Cargo home/target isolated. It uses the G0 fixture
preparer; no network. Source/model cache is read-only. The C harness links
the static library, invokes direct load_file, one-language APIs and LID,
feeds 100ms chunks, drains file output on every push and after finish,
and captures borrowed JSON before subsequent calls. Free objects in
dependency order. Two identical unformatted runs followed by a third
with TinyPar. Session clock is real monotonic but no sleeps: throughput
smoke, not wall-clock live latency. One repeated English fixture consists
of four exact English PCM clips separated by three synthetic silences
(36.16 sec), solely for boundary/replace event coverage.

Raw JSONL captures in results/ include generated recognition of the
licensed FLEURS recordings; retain [fixture attribution and separate
recording/text licenses](../../tests/fixtures/NOTICE.md). Treat transcription
and reference-text derivatives under CC BY-SA 4.0 with underlying source
attribution preserved; don't relicense as Apache-2.0 source. Code outside
results/ follows repository LICENSE. No audio other than original fixtures
already present; the scratch concatenation is not committed.

The sanity check enforces ABI, finalization, nonempty real-speech output,
empty silence output, finite/bounded timestamps, known event kinds,
positive measurements and observed long-input replace. Exact model
recognition accuracy is not an acceptance threshold. See
[actual evidence](../../docs/evidence/G1-01.md).
