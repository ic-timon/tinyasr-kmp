# Contributing & execution protocol

## Before work
- Read [plan](docs/plan.md) and [roadmap](ROADMAP.md), then inspect the issue and linked prerequisites.
- Use one isolated branch per reviewable slice, e.g. `spike/g0-03-toolchain` or `feat/g2-02-jni`. Check current Git status and preserve unrelated work.
- Prefer actual fixtures and clean consumers over mocks alone. Do not create placeholder targets and call them supported. Do not add Gradle as a second primary build unless a documented ADR is approved.
- Update the issue status: waiting-dependency → ready → in-progress → verified/closed; blocked requires a reason, evidence and a next action. Re-evaluate dependent issues after closing a prerequisite.

## Pull request checklist
- [ ] Related issue / scope; use `Closes #N` only if all acceptance criteria are met.
- [ ] Tests for success and intentional failure, including cancellation/cleanup where relevant.
- [ ] Actual commands and results, platform/architecture/toolchain, pinned model/fixture hashes if applicable.
- [ ] ABI/API/package and privacy impact documented; platform claims updated only with actual evidence.
- [ ] No private recording, token, credential, unverified license asset or generated binary committed.
- [ ] Reviewer can reproduce; any missing test or hardware explicitly marked.

Evidence record: issue ID | commit SHA | host/OS/arch | toolchain | model/fixture SHA | command | expected | actual | untested/failed | evidence link | verdict. Save durable reports under `docs/evidence/<issue-id>.md` or link CI run; don't put personal audio or machine secrets in artifacts.

## Change control
- API/ABI, build-system changes, licensing, packaging coordinates, privacy/access behavior, stable target support or additional cost require a documented ADR and maintainer approval.
- For missing device/runner or failed toolchain spike, record the failing command and logs, exact consequence, options and recommended next step. Never weaken the gate merely to close an issue.
- Keep core offline by default. Microphone access is explicit user-triggered and scoped; no default upload, persistence, or background recording. Review platform's permission contract before capture work.
- CI should initially use only local/reproducible tests and explicitly approved GitHub Actions configuration. Release publication and credential/signing steps require separate authorization.
