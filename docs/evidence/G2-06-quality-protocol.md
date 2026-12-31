# G2-06: draft quantified cross-platform quality protocol (#19)

**Superseded active scope (2026-12-31 14:30 UTC+08):** owner directs SDK regression using a small existing fixture set, not expanded ASR corpus/threshold calibration as a development or release gate. Historical results and this optional diagnostic proposal remain available, not required acquisition or acceptance. #19 real physical arm64/x86_64 and full strict same-device C/JNI still required.

**Owner direction, not thresholds or acceptance.** Timon selected
“同设备严格一致，跨平台独立量化验收（推荐）” on 2026-12-31 13:46
(UTC+08). The agreed distinction is full same-device independent C
versus actual JNI transport/event-chain strict equality, and independent
cross-platform multilingual quality evaluation against human references
plus timing/events (rather than treating Mac model output as ground
truth). Concrete corpus, metric limits, holdout and pass criteria below
are **proposals requiring separate review and owner approval**. An
existing failed comparison is not retroactively accepted. The existing
strict comparator, workflows, build and API are unchanged, #19 stays
open/blocked. Actual physical arm64 and actual x86_64 emulator runs
remain mandatory; no issue/dependency unlock or release permission.

## Scope and reproducible offline entry

Only existing locked FLEURS public fixture manifest, #67 observed
Android ARM64 16 KiB emulator JNI/direct C round-2 traces and #6 Mac C
round-2 references. See [provenance](G2-06.md),
[full schedule gaps](G2-06-strict-schedule.md),
[fixture-specific attribution](../../spikes/g2-06-android-runtime/results/NOTICE.md)
and [physical preparation](G2-06-physical-preparation.md).
No new actual inference, device/ADB/AVD/mic, fetch or assets.
Historical JNI call lengths are inferred and old FILE C omits
void/null calls; historical v2 strict full schedule **NOT_MEASURED**.
Logged available non-null packets and final units are not formal V2
proof. The Mac reference is a model output, not truth. The 3 speech
clips were selected shortest eligible read speech in a bounded prefix
of validation data, not a representative holdout; noise/accent
strata unmeasured. Repeats of one clip are not independent samples.

```sh
cd spikes/g2-06-android-runtime
work=$(mktemp -d /tmp/tinyasr-quality.XXXXXX)
python3 quality_diagnostics.py --output "$work/quality.json"
python3 -m unittest discover -s . -p 'test_*.py'
python3 strict_compare.py --historical
# The last command intentionally exits 2: incomplete historic evidence,
# strict Mac final FAIL, not a replacement acceptance.
```

The diagnostic is deliberately historical-only (no arbitrary declaration
of a new observed run). SHA256 pinned historical checksum list
`875ab05f0d533c3216a660e55acfc1fcec531b015a2e43c97e60f4712ccb5f04`
and fixture manifest
`726cc53b4ed91046bc2569f847d282bacda60217e1aae4419dccade8392eccfc`;
all actual #67 recorded payload digests, observed app input hash
table (15), direct C device hash lists including derived repeated
PCM, actual ABI10, recorded device/process/page-size and completed
diagnostic status, exact Mac references and human-reference SHA
(raw and source normalized text, both with LF). The source WAV,
model and PCM identifiers are locked by the existing manifests;
the offline diagnostic reads only trace/reference/manifest bytes
and previously observed input hashes, not models or rerunning
device inputs. A changed checksum, wrong/missing bytes, invalid
shape, mismatch, or retrieval-error marker fails closed; no
synthesized full schedule. New observed evidence must use the existing
strict V2 manifest/pin/independent provenance workflow; this tool
does not admit it.

Output contains generated transcriptions and text-reference derivatives,
**CC BY-SA 4.0** with FLEURS/FLORES attribution, recording sources
CC BY 4.0; retain output in local scratch, no raw report or audio
committed, uploaded or relicensed. Report emits Unicode database
version and exact SHA, sorted deterministic JSON. Exit 0 is successful
offline diagnosis only, not quality or runtime acceptance.

## Draft metric definition (version 1)

- Reconstruct each raw final text from observed timed units:
  preserve each text, order and join flag (insert one separating
  space unless joinPrevious, no leading separator). Keep actual
  units and original raw packets in pinned evidence; report
  reconstructed raw human/Android C/JNI/Mac text, every normalized
  token sequence and edit positions. No language rephrasing.
- Apply Unicode NFKC, casefold, NFKC again to width/case normalize.
  Map Unicode punctuation categories and whitespace to boundaries.
  English WER splits on whitespace after that mapping (apostrophes
  and hyphens delimit words), no stemming or digit expansion.
  English also gets codepoint CER. Mandarin (zh-Hans) and Cantonese
  (yue/Hant) primary CER on remaining Unicode codepoints (remove
  whitespace and punctuation; keep Latin letters/digits/symbols/
  combining marks; no segmentation dictionary, no script conversion
  or lexical equivalence). CJK WER is NOT_APPLICABLE, not artificially
  tokenized on individual words. No silent simplified/traditional,
  Cantonese orthography or code-switch substitutions.
- Levenshtein errors (S+D+I) / reference token count; never divide
  by hypothesis length. Minimum edit distance first; among tied
  alignments maximize exact matches, then deterministic traceback
  M/S/D/I priority. Emit matches/subs/deletes/inserts, original
  indices and edit items. Preserve raw text and raw exact comparator
  independently. Empty reference has no WER/CER denominator (null),
  insertion count/false positives separate. Matrix budget max 4096
  tokens and 1,000,000 cells; too large invalid for this draft.
- Per target/mode/case compare to human raw transcript where present
  (repeat uses four copies of same reference; silence synthetic).
  Report cross-host Android JNI versus Mac C score separately;
  Mac is only a diagnostic reference. Per language/condition/mode
  pooled error rate (sum errors/sum reference tokens, counts) and
  sample macro rate (mean defined per-case rates, denominator
  macro case count). Exclude repeat-derived from independent
  language aggregate; never fold silence into a WER average.
  Per-case errors and worst strata must remain visible.
- Align raw final timed units by exact unit text (the same bounded
  minimum-edit/max-match algorithm). Keep text substitutions,
  insertions/deletions, join changes and original indices. For
  matched exact-text pairs calculate absolute start/end deltas in
  ms using decimal text values (no timestamp rounding); nearest-rank
  P50/P95/max of matched endpoints, exact-text pair count and two
  coverage denominators: exact pairs / all reference units and exact
  pairs / all hypothesis units separately (null for zero denominator).
  Thus one reference match plus 99 hypothesis insertions gives
  100% reference and 1% hypothesis coverage, not 100% both. Substituted
  pair endpoints separate, not credited as equal-text timing; missing/
  extra units have no paired timing, not zero error. A single
  Cantonese sentence unit is not individual character/word timing.
  Human time boundaries not annotated in historical corpus:
  **NOT_MEASURED**; cross-host deltas are not timestamp accuracy.
- Historical LIVE event diagnostics align ordered type/phase/frame-end/
  ordinal within packet; any order or count difference is explicit.
  Separate partial open/tail unit alignments and endpoint distribution,
  with exact paired-event counts/coverage in both directions and
  all partial unit counts/coverage, **including units in unmatched
  events**. Substituted/inserted/deleted units within matched events
  and unit counts in unmatched events are exposed separately. This
  measures repeated partial emissions, not unique final units.
  Commit/replace, EOU count/time/probability delta (all matched EOU,
  unmatched listed), finish frame and exact finish packet equality.
  Include raw non-null packet slot hashes, lexical/parsed and frame
  comparison separately. Audio frame boundary is not wall-clock
  latency; real latency/RTF requires new actual measured trials.
- Silence: report unexpected-unit presence/count even for protocol-valid
  empty-text units separately from raw nonempty text-unit count and
  normalized nonempty text-unit count. A punctuation-only unit is raw
  nonempty but normalized empty; an empty unit is neither, yet still
  an unexpected unit. Count entire LIVE and partial-event subsets for
  unit-bearing, raw text-bearing and normalized text-bearing events
  separately; final raw rendering length/nonempty is separate from
  source unit text (join may introduce spaces). Preserve transient
  hallucination even if final empty. Per mode/role report actual
  no-speech clip, frame/seconds denominators and separate final/any
  clip counts/rates for each of the three definitions (null if zero
  clips). Empty reference is not a 0% WER/CER success. EOU separate;
  future noisy no-speech is not equivalent to zero PCM.

## Observed historical diagnostic (no new runtime)

Exact repeated deterministic report from pinned inputs, 10 fixture/
mode groups, every available same-device non-null JNI and direct C
packet sequence + final units exact, full strict V2 NOT_MEASURED.
Cross-host strict Mac final **FAIL** (4/10 groups). Counts below are
primary metric to human text; Android direct C equals Android JNI.

| Case | Metric | FILE Android / Mac (errors/ref tokens) | LIVE Android / Mac |
| --- | --- | --- | --- |
| English | WER | 1/17 (5.88%) / 1/17 | 1/17 / 1/17 |
| Mandarin | CER | 0/14 / 0/14 | 0/14 / 0/14 |
| Cantonese | CER | 3/17 (17.65%) / 3/17 | 3/17 (17.65%) / 2/17 (11.76%) |
| Repeat English (stress only) | WER | 4/68 / 4/68 | 4/68 / 4/68 |
| Silence | n/a | 0 final units / 0 | 0 final units, 0 text-bearing LIVE events on both |

English common error is one substitution per original clip; not an
Android transport error. The explicit normalized cross-host Cantonese
LIVE error is **2/17 character substitutions** (11.76% relative to
Mac model text; Android human CER 5.88 percentage points higher).
The differing sentence prefix is material lexical change, not rounding.
Its single substituted timed unit has equal start/end times, but
**zero equal-text matched units** (0/1 in both directions); substituted endpoints are separate
and match-only timing is null, not zero. No character-level timing.
All other cross-host normalized text scores equal for the primary
metrics in this tiny corpus; identical errors on both hosts do not
establish accuracy.

Final equal-text matched endpoint deltas: en FILE 34 endpoints,
P95/max 40/40 ms; en LIVE 34, max0; zh each mode 22 max0; yue FILE
2 max0; yue LIVE 0 (2 substituted endpoints both zero); repeat FILE
136 and LIVE136 endpoints, P95 0/max40ms each. Silence has no paired
endpoints. The four failing fixture/modes are en FILE, yue LIVE,
en-repeat FILE/LIVE, as previously observed. Aligned timing values
are not universal bounds or human ground truth.

All historical LIVE ordered event keys (type/frame/ordinal) match
for this corpus; raw events still differ. 30/576 available non-null
cross-host packet slots differ across modes (not full V2 schedules).
LIVE changed events: en 4, zh0, yue3, silence0, repeat20.
Matched partial endpoint maximum en40ms, zh0, yue0 (four substituted
endpoints separately, 10/12 equal-text partial units in both
directions), long repeat **160ms** (1,178 matched endpoints,
P95=0; the large discrepancy is visible, not averaged away).
EOU: en 2, long repeat9, all matched time offsets exact; maximum
probability delta .006 and .011 respectively. Partial event coverage
17/17 en, 10/10 zh, 14/14 yue, 1/1 silence, 64/64 repeat in both
directions; partial unit coverage en144/144, zh53/53, yue10/12,
repeat589/589, silence0/0 (null); no units in unmatched events in
these specific historical runs. Final all other nonempty directions
100%, silence null. Actual no-speech denominator per mode/role one
clip, 32,000 frames / 2 seconds; zero unexpected-unit, raw and
normalized false-positive clips (not a representative rate).
Actual long repeat
replace/EOU present; finish packets differ for yue and repeat, exact
schedule acceptance not proved. No wall-clock latency or human time
annotation. Current results remain historical diagnostic failures/
incompleteness, not a pass under either proposed quality limit.

## Fresh corpus and preregistration (calibration target only)

**2026-12-31 14:01 UTC+08 update:** Timon approved the sample-count
and numeric accuracy values below *as calibration targets*, not formal
acceptance thresholds, permission to acquire new assets or a corpus
holdout claim. Concrete sample rights, metadata and availability,
actual calibration results and preregistered final thresholds remain
separate gates. See the [actual metadata-only preparation and next
approval scope](G2-06-corpus-prereg.md). The remaining timing/event/
silence candidate limits below are still proposals, measured
separately; no gate changes.

Before inspecting future held-out outputs, freeze a versioned corpus
manifest and scoring protocol, including language-specific reference
guidelines and candidate thresholds accepted by maintainer. Suggested
first pilot and holdout:

| Stratum | Draft coverage, per intended language (en, zh-Hans, yue/Hant) |
| --- | --- |
| Speech baseline | At least 120 distinct utterances per language, >=20 verified speakers if available; balanced short (<5s), medium (5–15s), long (15–60s). Separate read vs conversational, diverse verified accent/dialect/age-region metadata only where consent allows; unknown metadata explicitly unmeasured. |
| Acoustic conditions | Clean and real/noisy recorded speech plus controlled licensed noise at documented SNR; balanced language/duration. Avoid music, private or sensitive recordings, no inferred demographic labels. |
| Stress | Distinct long passages (60s–5min), repeated/chunk-tail/EOU cases, short utterance and pauses, punctuation, mix of script/digits/Latin. Report repeated audio separately from independent corpus. |
| No speech | At least 100 no-speech clips (2–30s per condition where possible), synthetic zero and independently licensed non-speech environmental recordings; count transient + final false positives and EOU separately. |
| Time annotation | Independently annotate actual speech/word or sentence/utterance boundary at supported unit granularity on >=30 samples/language spanning conditions; consensus and uncertainty, no fake Mandarin/Cantonese character-level alignment. EOU reference pauses/end-of-turn labels separate from word times. |

This is an approved calibration sizing target only, not a selected or acquired corpus. First confirm availability/permissions,
and budget; no downloads, scraping or new model distribution
authorized. Require exact source revision, per-item license (including
underlying text rights), attribution, reference bytes/PCM/chunk
schedule/model/ABI hashes, explicit reference/transcript provenance
and human review (including native Cantonese annotator and script/
orthography guidelines). Separate calibration vs untouched holdout
by speaker/session/source and duplicate text/audio hash; pre-register
IDs, stratification/sample counts, allowed normalization and metrics,
denominators and thresholds before target evaluation. Historical
short clips were used for development, not holdout. Do not claim
upstream training independence without evidence; report potential
contamination. No post-hoc replacement of difficult clips or changing
thresholds based on observed outputs. Any revision needs new version,
independent review and a new untouched holdout. Preserve privacy:
no personal audio, microphone access, account IDs or raw logs beyond
approved public test corpus. Report missing consent/metadata as
unsupported evidence, not synthetic replacements.

### Candidate numerical gates for calibration/owner review only

The listed clean/noisy accuracy values are approved as calibration
targets only; other numerical values remain proposed engineering
budgets. None is an active PASS/FAIL threshold and not derived merely by
setting limits to 40ms/160ms observations. A separate calibration
corpus can inform review; freeze chosen limits *before* independent
held-out runs. Poor/insufficient calibration changes scope or
requires a new proposal, not retrospective acceptance of #67.

| Metric | Initial draft to discuss, per platform/language/mode and condition |
| --- | --- |
| Real human reference accuracy | Clean read/speech: en WER <=15%, Mandarin CER <=15%, Cantonese CER <=25%; noisy speech: <=25/25/35% respectively. Check both micro/pooled and macro rates with denominators and speaker-cluster confidence intervals when sufficient; no averaging language/condition failures away. Candidate regression budget versus independently measured approved comparison platform human-reference rates +3 percentage points clean/+5 noisy per stratum; investigate worst-case and material lexical differences, not substitute cross-host text equality for quality. |
| Time accuracy | Human annotated endpoint P95 <=120ms, max <=300ms at actual unit granularity (annotation uncertainty explicitly reported); only align supported units. For cross-host matched endpoint diagnostic P95 <=80ms / max <=200ms final; partial P95 <=200ms / max <=400ms; propose >=95% equal-text unit alignment coverage in clean stratum for **both** reference and hypothesis denominators (final and partial independently, including unmatched-event units) or separate review of low/undefined coverage. Count substituted/unmatched explicitly; incomparable/absent timestamps cannot pass on a null/zero statistic. Draft coverage and error limits need calibration; no threshold approved. |
| Events and tail | Strict full V2 C/JNI equality on same device stays a hard gate (all calls, void/null, parsed payload, unit/time/join, ordered Replace/EOU, EOF/finish). Cross-platform check actual lifecycle and loss/duplicate/ordered-event hard invariants separately; compare partial revisions, EOU annotations (draft F1 >=0.90 with preregistered matching window, e.g. +/-300ms), endpoint/finish and long tail separately. No omitted drain or finish mistaken for a valid event result. Never use quality thresholds to excuse bridge errors. |
| Silence | Zero unexpected units (including empty units) and raw/normalized textual output, final or transient, for fixed zero-PCM smoke; candidate <=1% no-speech clip unexpected-unit or text false positives (separate explicitly defined rates) on preregistered licensed no-speech conditions, per platform/mode, denominator >=100; record actual counts and statistical confidence, no zero denominator accepted. |

Choose metric limits, corpus and human timing annotation procedure
with owner before implementing a new acceptance rule. Existing
strict comparator semantics and historical exit status remain
unchanged in this PR. Independent actual Mac and Android physical
arm64/x86 runtime tests with full V2 same-device C/JNI on the exact
pinned artifacts/corpus, real foreground/background lifecycle,
cancel/close/resource checks and evidence must still run. Approved
quantified quality policy would supplement those gates; #19 cannot
close by report-only, historical metrics or synthetic tests. Other
platform/consumer/release and privacy constraints unchanged.

## Actual local verification

This docs/spike-only change on the authorized Mac used Python3.14.7,
Unicode DB16.0.0, no network/downloads. New unit tests cover
normalization (English punctuation/width, CJK script preservation),
minimum Levenshtein error via exhaustive small sequences, explicit
S/D/I/empty denominator, repeated alignment/tie/budget, join/
unmatched/substituted unit timing and bad missing/invalid lengths,
partial/EOU/order/tail and transient silence, corrupt historical
checksum/fixture/trace/observed hash provenance and retrieval marker,
actual measured historical scores with deterministic repeat.
Baseline strict/full trace and physical-preflight tests unchanged.


Initial tests 36/36. Independent review required precise distinction
between unexpected empty/punctuation/text units in silence, and explicit
bidirectional coverage including units in unmatched partial events.
Added deterministic tests for those three unit kinds, zero no-speech and
timing denominators, insertion-heavy coverage, and unmatched events/units.
Corrected actual offline discovery **39/39** (13 new, 26 existing).
Successive corrected network-denied/offline diagnostic reports
byte-identical, 398,506 bytes, SHA256
`83aab762af0a29134f27954d98fcaa9c8308c68ef8bcf0c0cb06b7bf9ce95bd1`;
the raw licensed text is retained only in scratch. Refuses existing
output rather than overwriting it. Existing strict historical command
returned exit2 as required, receipt byte-identical to #77
`5077fdadd7631e58ac61619e0bf7f43dad49b568e98920867682a0984c2d04a8`.
No formal observed V2 result was generated or sealed, no threshold or
new runtime claim.
