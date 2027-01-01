# Offline Maven producer handoff (development only)

Related #25/#41. Independent producers may hand off already reviewed
private artifacts without writing into the same Maven repository.
This assembler is deliberately **not** a publisher, signer, provenance
attestor, or release gate. It does not build or fetch anything. It
requires an explicitly reviewed plan with exact producer scopes,
source commit declarations, independent receipt SHA256 pins and
exclusive complete module ownership. The declared source commit is
review evidence, not inferred from arbitrary input bytes; the existing
#133 receipt did not embed sourceCommit. If a receipt contains that
field it must match the reviewed producer declaration. Never create a plan from
unreviewed producer assertions. The committed plan accepts only the
historical exact approved #133 Mac candidate, not current main bytes.

The root module must have one owner; each declared leaf must exist and
the root's Gradle redirects must match exactly, including every
concrete leaf variant name and attributes (no duplicate variants,
redirect payload, or mismatched platform/usage). Duplicate module/file
ownership is refused even if byte-identical. The input receipts and
all declared artifact sizes/hashes and license notices must match.
Local-only Maven metadata and resolver bookkeeping are excluded, other
unexpected files are rejected. Root/leaf POM identities and GMM
component, file checksums and redirect references are validated without
rewriting metadata. Native architecture/ABI/input identity were
independently verified by each reviewed original producer; this tool
does not re-attest or promote them. The handoff is private, not a
distribution package; all other platform gates remain unchanged.

Use existing project-owned scratch paths and reviewed receipt:

```sh
scratch=$(mktemp -d /private/tmp/tinyasr-maven-handoff.XXXXXX)
python3 spikes/maven-handoff/assemble.py \
  --plan spikes/maven-handoff/mac-alpha1-plan.json \
  --producer mac-arm64 "$EXACT_133_REPO" "$EXACT_133_NOTICES" \
    "$PWD/spikes/alpha1-local-maven/aporia-local-receipt.json" \
  --output "$scratch/handoff"
```

Paths must be physical /tmp paths, output outside Git trees and not
already present. The output directory is created exclusively after
all inputs validate. Copy and recheck into private staging; the single
rename to `handoff/complete` publishes a complete local tree
(`repo`, `notices`, `handoff.json`). A failed/interrupted unpublished
staging is not a valid handoff. No pre-existing output is overwritten.
The caller owns stable private directories during this operation; this
is not an adversarial concurrent-writer filesystem security protocol.

Actual macOS ARM64 local invocation with the exact previously reviewed
#133 private repository/evidence and committed receipt succeeded:
13 artifact/metadata files, three modules, four notices. The actual
handoff.json SHA256 is
`25279439be4259f0a9a2189b7291530534e488cbbff684c444817c7b7d516190`.
It preserves all original bytes, the approved exact coordinate
top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1, and previous root metadata.
No SDK build/inference rerun; #133 is the actual prior SDK runtime
receipt. Five focused model-free synthetic tests passed: disjoint
producer modules and no overwrite, missing/colliding/mixed-version
producer plan, tampered receipt or artifact, mismatched/missing
variant attributes, duplicate variant names and redirect payload,
and explicitly mismatched receipt source identity. Synthetic data validates
assembly behavior only, not platform support. No actual multi-host
artifact transfer or cross-host publication, no release, signing,
uploaded binaries/models, public registry, or new dependencies.
