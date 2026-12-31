# Third-party license inventory (G0-02)

This is an inventory and source/attribution record for the pinned upstream
inputs, **not** a license declaration for the tinyasr-kmp project itself and
not a release authorization. No model, training data, upstream library,
prebuilt WASM module, or other binary is distributed by this change.
The exact pins, source-file hashes, model catalog, and license text hashes
are in [upstream.lock](../../upstream.lock).

| Input | License and evidence | Notice/redistribution handling |
|---|---|---|
| TinyASR Rust library, C headers, and upstream browser glue at [c2e03f2](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) | Apache-2.0, [manifest](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/Cargo.toml), [LICENSE](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/LICENSE), [README](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/README.md); checked-in [exact text](licenses/tinyasr-source-Apache-2.0.txt). | Preserve the license, applicable attribution and notices and identify modified files. No separate NOTICE/COPYING/COPYRIGHT file was present in the pinned source tree. The earlier [license change](https://github.com/dkaraush/tinyasr/commit/ded454fb883c967cbb970a866170ada4b7f85fc9) is an ancestor of this pin; do not import previously GPL-licensed code or other versions under this conclusion. No external Cargo packages were resolved by the two checked manifests. |
| Telegram TinyASR quantized ASR model packs and **TinyPar** paragraph model | Apache-2.0, [fixed model revision and card](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/README.md), [LICENSE](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/LICENSE), [exact license text](licenses/tinyasr-models-Apache-2.0.txt). Both GitHub and HF model cards explicitly cover their own models directories. | Preserve license and attribution. Include only independently verified selected model files, if and when distribution is approved. Use the HF revision and its own compressed SHA-256, not a different gzip encoding from GitHub. |
| Telegram **TinyLID** spoken language model | Apache-2.0 for the TinyASR model pack under the same fixed model-card/license evidence; upstream describes a Whisper-tiny encoder. [OpenAI Whisper](https://github.com/openai/whisper/blob/86098128c0b4f24f0e2aa2994de830614b474227/README.md#license) confirms MIT for code and weights; [MIT license](https://github.com/openai/whisper/blob/86098128c0b4f24f0e2aa2994de830614b474227/LICENSE), [exact copy](licenses/whisper-MIT.txt), copyright OpenAI, 2022. | Preserve both Apache-2.0 and the Whisper MIT text conservatively for TinyLID. TinyASR's published cards do not identify the exact original Whisper checkpoint revision; the referenced Whisper commit is the licensing source, not a claim that it identifies the TinyLID training checkpoint. No original Whisper model is fetched or distributed here. |
| **Silero VAD** (included as `silero_vad.onnx.gz`) | MIT, copyright Silero Team, 2020-present. [Silero LICENSE](https://github.com/snakers4/silero-vad/blob/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/LICENSE), [exact copy](licenses/silero-vad-MIT.txt). The decompressed HF and GitHub artifacts are byte-identical to [official ONNX](https://github.com/snakers4/silero-vad/blob/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/src/silero_vad/data/silero_vad.onnx) at that verified commit, SHA-256 in the lock. | Keep the upstream MIT copyright and permission notice; do not relabel Silero as Apache-only. |
| YODAS v3 training corpus; Kotib.ai collaboration | TinyASR's pinned model card reports training primarily on [YODAS v3](https://huggingface.co/datasets/espnet/yodas3), with per-source dataset attribution; the link resolves to [YODAS v3.1 card](https://huggingface.co/datasets/espnet/yodas3.1/blob/0f84863482334602de47c4bfe2ff8f0b1dd25a46/README.md), whose dataset metadata says CC BY 4.0 and whose description says underlying audio was originally CC BY 3.0; it separately credits [Kotib.ai](https://kotib.ai/) for Uzbek data collection/benchmarking. | Record this attribution as upstream states it. No corpus audio, checkpoints, training scripts or per-source data are included here. The exact training dataset/checkpoint revisions are not specified by TinyASR; this inventory does not claim a full training-data audit. |

## Release boundary

The verified source and corresponding model-card license declarations are
sufficient to establish the G0 input pins. This is not a complete future
distribution review: preserve upstream notices, check any selected asset's
actual bytes against the lock, and rerun compatibility/inference and
release type-specific checks before shipping. The other 35 runtime files
have only pinned remote metadata; they are not yet byte-tested and must
not be represented as vetted distributable payloads. A later dependency
(e.g., capture engine or fixture corpus) requires its own license review.

## G1-03 JSON parser dependency

The internal common event parser declares
org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0, with matching
serialization-core transitively. Both release POMs declare Apache-2.0:
[JSON POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-serialization-json/1.11.0/kotlinx-serialization-json-1.11.0.pom)
and [core POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-serialization-core/1.11.0/kotlinx-serialization-core-1.11.0.pom).
No dependency source or compiled dependency artifact is copied into
the repository; production distribution/complete notices must be
verified at the release gate. The generated G1-03 golden text retains
its distinct [fixture attribution](../../tinyasr-kmp/test/events/GoldenEvents.NOTICE.md).

## G1-05 coroutine dependency

Internal lifecycle uses org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2;
deterministic host tests use kotlinx-coroutines-test:1.10.2 (test-only).
This is the same core version verified in G1-02 proposal. Official release
POMs declare Apache-2.0:
[core POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core/1.10.2/kotlinx-coroutines-core-1.10.2.pom)
and [test POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-test/1.10.2/kotlinx-coroutines-test-1.10.2.pom).
No dependency binary/source is copied into the repository; release gate
must verify final dependency set and notices.

## G8-03 optional desktop audio dependency

Owner Timon approved **miniaudio 0.11.26 + MIT-0** on 2026-12-30 at
23:37 UTC+8. Exact upstream [commit 877ea4a7](https://github.com/mackron/miniaudio/tree/877ea4a7c2601c7b0f2a44e83dfac42e6470fea6),
[original LICENSE](https://github.com/mackron/miniaudio/blob/877ea4a7c2601c7b0f2a44e83dfac42e6470fea6/LICENSE)
offers Unlicense OR MIT-0; this project selects MIT-0, separately from
SDK Apache-2.0. The standalone LICENSE declares Copyright 2025 David Reid;
the header's MIT-0 statement declares Copyright 2026 David Reid. Preserve
both explicitly, along with copyright/disclaimer and original
[license text](licenses/miniaudio-0.11.26-LICENSE.txt), verified SHA256
457f1b500e0adf6bc059edddfa78a2f62012e7c3bb43476c20e0bd23b25ba0eb
and Git blob 2f9423addfe68aa01449ba885d56d832f04b5e8e.
The [dependency lock](../../tinyasr-audio/desktop/miniaudio-candidate.lock.json)
records exact source files, hash and blob; fetch on demand in isolated
build scratch and verify before compile. No miniaudio source or binary
is committed. The explicit local Mac JVM audio JAR and Native KLIB stages include the
verified compiled dependency, with its MIT-0 attribution/license and the
SDK Apache-2.0 license (license sidecars in the local Native locator);
no release, model, recording or playback.
Linux/Windows actual
system dependencies and release notices still need host-specific review.
Dependency inclusion/license approval is not microphone or release
authorization.
