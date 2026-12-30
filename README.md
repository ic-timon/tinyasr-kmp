# TinyASR KMP

A planned Kotlin Multiplatform SDK for the on-device [TinyASR](https://github.com/dkaraush/tinyasr) speech recognition engine.

**Status: engineering planning / feasibility.** No runnable SDK or published package yet. Planned API examples are design sketches, not available interfaces.

## Scope

- Offline transcription and streaming recognition with a task-oriented, coroutine-friendly Kotlin API.
- Android and iOS, JVM desktop (macOS, Linux, Windows), supported Kotlin/Native targets and browser via Rust Wasm + Worker; each target requires real inference and independent consumer verification.
- Optional `tinyasr-audio` microphone capture and explicit WAV output. Core recognition never requires microphone permission.
- Amper / Kotlin Toolchain as the proposed single build manager, subject to a reproducible feasibility gate.

## Project management

- [Technical plan and acceptance criteria](docs/plan.md)
- [Roadmap and release gates](ROADMAP.md)
- [Milestones](https://github.com/ic-timon/tinyasr-kmp/milestones)
- [Issue backlog](https://github.com/ic-timon/tinyasr-kmp/issues)
- [Execution and evidence protocol](CONTRIBUTING.md)

Upstream source, model and third-party license verification is part of G0. No model weights or native artifacts are distributed at this stage.
