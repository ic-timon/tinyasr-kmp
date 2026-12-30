# TinyASR KMP contributor instructions

1. Read the assigned GitHub issue, its prerequisites, [CONTRIBUTING](CONTRIBUTING.md),
   [plan](docs/plan.md) and [roadmap](ROADMAP.md). Work in an isolated branch
   for one ready issue. Preserve unrelated changes.
2. For build, native, packaging or version changes read [testing](docs/testing.md),
   [toolchain lock](toolchain.lock.json) and [ADR-0001](docs/adr/0001-amper-packaging-adapters.md).
   Use the pinned Kotlin Toolchain wrapper for builds and
   scripts/test-project.py for tests. Web/Playwright tests require explicit
   project-local or disposable browser cache and disabled GC; never run
   bare all-platform test commands against shared browser caches. The stub experiments under
   spikes/g0-03 are isolated proof, never production module dependencies.
3. For model, inference or fixture changes read [upstream.lock](upstream.lock),
   [third-party inventory](docs/third-party/NOTICE.md) and [fixture README](tests/fixtures/README.md).
   Verify bytes and provenance; do not commit weights, private audio or secrets.
4. For platform support claims check [matrix](docs/platform-matrix.md).
   Compile/package/stub tests are not real-model inference or SDK consumer
   proof. Record unavailable hosts and permissions rather than claiming support.
5. Before requesting independent review run the applicable commands in
   testing.md, run git diff --check, and record command, actual result and
   limitations in docs/evidence/ for the issue. Close only accepted gates;
   never self-merge or publish/tag a release without owner approval.
