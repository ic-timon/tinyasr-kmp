# Release handoff draft — offline only

Related #46. The maintainer's intended order is GitHub Release first,
then Maven verification. This directory contains a small inert
receipt comparator; **no workflow, credential, remote API call,
tag, publication, or release authorization**. All tests use fake
data and do not establish a platform, trust, or release PASS.

A future explicitly approved manual CI run should use a single
workflow with dependent jobs. GitHub's
[trigger rules](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/trigger-a-workflow#triggering-a-workflow-from-a-workflow)
prevent a release made by the ordinary Actions token from starting
another release-event workflow. Do not add a PAT or work around that
protection: use a success-dependent Central job in the same run.

Draft sequence (pseudocode only, not executable workflow):

    manually approved exact candidate, version, commit, destinations
        -> existing platform/trust/signing gates and immutable reviewed manifest
        -> GitHub release job
           create only if explicitly approved and no existing tag/release
           observe published release ID, actual resolved tag commit,
           prerelease state and exact uploaded asset identities
           compare against reviewed manifest; persist exact handoff
        -> Central verification job (needs successful GitHub job)
           re-observe exact GitHub release and validate handoff on resume
           upload only separately approved exact signed bundle USER_MANAGED
           persist deployment ID bound to handoff and exact bundle digest
           poll exact deployment; VALIDATED is not PUBLISHED
        -> report outcome; separate publication approval still required

The [Central Portal API docs](https://central.sonatype.org/publish/publish-portal-api/#uploading-a-deployment-bundle)
describe USER_MANAGED deployments and distinct validation/publication
states. This helper only compares observations. Future authorized
adapters must query actual GitHub release and resolved tag (peel
annotated tag to commit, not target_commitish alone), verify the
actual asset bytes/digests, capture the Central upload response and
poll exact deployment ID. Do not derive success receipts from the
candidate or replace remote observations with assertions.

## Data and entry points

The normalized receipt records are not raw GitHub/Central responses.
They are inputs from future independently authorized adapters. Their
authenticity and persistence are outside this offline helper. All
fields are JSON and exact; duplicate keys are invalid.

- Reviewed plan: repository `ic-timon/tinyasr-kmp`, version, tag
  (`v` + version), full commit, prerelease Boolean, manifestSha256,
  synthetic Boolean. The plan must be individually approved; this
  example makes no release version/scope decision.
- Manifest: repository/version/tag/commit, files mapping safe
  relative paths to exact size/SHA256, githubFiles list selected from
  files, centralBundle path also in files. The explicit Central
  bundle can be a separate input, not necessarily a GitHub asset.
  For an actual signed bundle, its exact identity needs separate
  reviewed input before this handoff; do not infer it from #148's
  unsigned set. The local files directory must contain exactly
  the manifest files, outside Git in stable private scratch.
- GitHub receipt: repository/tag/resolvedCommit/releaseId, draft
  false, matching prerelease/synthetic, result `created` (first
  authorized run) or `existing` (retry), assets map from actual flat
  release asset names to size/SHA256 including the exact manifest
  uploaded under `release-manifest.json`. The helper verifies
  selection, name collision, bytes and exact identity. It returns
  a handoff with no authorization.

    python3 spikes/release-handoff/handoff.py github \
      --plan "$REVIEWED_PLAN" --manifest "$EXACT_MANIFEST" \
      --files "$PRIVATE_FILES" --release "$OBSERVED_RELEASE"

A prospective retry must add `--prior "$PERSISTED_HANDOFF"` and
observe the same existing release ID, tag/commit, artifacts and
manifest. Missing prior after a crash or a collision requires
maintainer review; **never recreate, overwrite, or delete** a release.

- Central upload receipt: exact handoff object, publishingType
  USER_MANAGED, deploymentId, observed result `uploaded` or
  `existing`. Status receipt: exact deploymentId, deploymentState,
  errors object (normalize absent/no errors to empty object only
  after actual API observation). Outputs distinguish validation
  from publication; PENDING/VALIDATING/PUBLISHING is not accepted as
  either terminal state. Unknown/failed/error or mismatched ID fails.

    python3 spikes/release-handoff/handoff.py central \
      --handoff "$PERSISTED_HANDOFF" --upload "$OBSERVED_UPLOAD" \
      --status "$OBSERVED_STATUS"

For a Central retry, pass the previously persisted output's
`binding` object as `--prior`. A same-deployment observation may
be reviewed; a changed deployment ID or missing prior is rejected.
No upload retry is automated. VALIDATED never implies authority
to publish; even a PUBLISHED observation is not an authorization.

## Evidence and limitations

Four focused synthetic test cases passed on the existing Mac:
actual local CLI entry for successful GitHub comparison and same-ID
retry; mismatched tag, resolved commit, draft/asset and changed
local bytes rejected; Central validation vs publication/pending
and failed/error/mismatched status, wrong publishing mode and
missing-prior retry rejected; a synthetic Git checkout input and
bool/int-alias substitutions in retry/upload receipts were rejected. No hosted run, actual remote release,
namespace ownership verification, signing or deployment was done.
Neither this draft nor #148 unsigned shape can independently
satisfy #46. Existing exact #133 source-free core-only PCM
consumption (decoded 16kHz mono float input) is linked in the
[local Mac public consumer evidence](../alpha1-local-maven/README.md).
No new runtime validation was performed.
