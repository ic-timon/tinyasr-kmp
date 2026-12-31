# G2-06: calibration target and corpus preregistration preparation (#19)

**Superseded active scope (2026-12-31 14:30 UTC+08):** owner directs SDK regression using a small existing fixture set, not expanded ASR corpus/threshold calibration as a development or release gate. Historical results and this optional diagnostic proposal remain available, not required acquisition or acceptance. #19 real physical arm64/x86_64 and full strict same-device C/JNI still required.

**Maintainer decision (2026-12-31 14:01 UTC+08):**
“批准作为标定目标，正式阈值另审（推荐）”.
Specifically en/zh/yue >=120 distinct clips each, >=20 verified
speakers each, >=100 no-speech clips; candidate clean WER/CER
<=15/15/25%, noisy <=25/25/35%. Time, event and silence separate.
These are **calibration goals**, not thresholds for formal release or
acceptance. First verify public corpus rights, available sample
counts/identity, preregistration and real calibration results, then
ask maintainer to approve the formal thresholds before executing the
held-out evaluation. No new assets/download/recording permission.
The previously approved same-device full V2 strict C/JNI gate,
existing strict cross-host comparator and observed failure, #19
physical arm64 and actual x86_64 runtime, all other gates remain
unchanged. #19 remains OPEN; no dependencies unlocked.

## Primary-source research and actual existing FLEURS metadata

Sources reviewed read-only, no audio/model fetch. Official
[FLEURS card](https://huggingface.co/datasets/google/fleurs),
[paper](https://arxiv.org/abs/2205.12446), and pinned revision
[70bb2e84b976b7e960aa89f1c648e09c59f894dd](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd).
The pinned online file view was unavailable in the browser; exact
already-authorized G0-04 project scratch metadata is independently
rehashed against [existing fixture manifest](../../tests/fixtures/manifest.json)
and official pinned HF catalog, not another moving revision:

- HF API pinned catalog SHA256
  `4240190d58add564acef834d0d31ad216ede6bf590dd2ef5a71f6d7fb0245121`,
  revision exact, metadata reported public/non-gated and license
  CC BY 4.0. Card SHA256
  `688f79f2a5c731af3796e9f683eb02f9b3f09d040decd8c5625d0f37098e71c6`,
  385,614 bytes. Only existing metadata was read. Full audio
  archives **not previously byte-verified**, LFS digests below are
  official catalog declarations. Only known G0-04 acquisition
  scratch was inspected for exact dev archive filenames; none
  were found. G0 previous bounded prefix extraction of three clips
  did not retain full dev archives.
- Read speech in 102 languages, recordings per source sentence
  (card says about 1–3, average 2.3). Card distinguishes train
  speakers from dev/test collectively, not verified dev-vs-test
  speaker/session disjointness. Actual pinned feature list:
  id, num_samples, path, audio, transcription/raw_transcription,
  gender, language/language group IDs. **No speaker ID, session ID,
  recording-level acoustic clean/noisy annotation, independent
  human timing or conversational segment label.** Do not infer a
  speaker from filename, gender, geography, utterance count or
  audio fingerprint. No demographic data copied. Human annotation
  quality and speaker count not measured. Training overlap with
  TinyASR model unknown. Raw source transcript is a translated
  reading script, not yet independently verified against new audio.
- Actual per-locale **complete dev TSV** hashes (already cached,
  no new access) match the G0 fixture pin and Git blob. Each has
  seven fields; use source sentence ID, recording member, raw
  and supplied normalized transcript, num_samples; no speaker
  or session ID. Counts computed from exact TSV bytes, not
  inferred from number of examples. Test counts are **card
  metadata only**, test TSV/audio untouched.

| Locale/target | Actual dev rows / distinct source sentence IDs | Duration rows <5s / 5–<15s / 15–<60s / >=60s | Official test examples (not read) | Full dev estimated 16k f32 PCM bytes |
| --- | ---: | ---: | ---: | ---: |
| en_us / en | 394 / 150 | 24 / 346 / 24 / 0 | 647 | 240,971,520 |
| cmn_hans_cn / zh-Hans | 409 / 150 | 16 / 323 / 70 / 0 | 945 | 292,864,000 |
| yue_hant_hk / yue (Hant) | 362 / 148 | 10 / 287 / 65 / 0 | 819 | 262,940,160 |

This is not enough to demonstrate balanced short/medium/long at
the proposed 120 each (only 10 short Cantonese *rows*, for example).
Distinct source text per locale is not distinct speaker/session;
speaker count **NOT_MEASURED**, no ≥20 claim. No actual no-speech
corpus, no timing or realistic noise condition measurement.
Use existing historical three clips, zero silence and repeat for
development only; no new observed or held-out evidence.

### Rights and annotation prerequisites

Recordings CC BY 4.0; underlying FLORES-101 translated text retains
CC BY-SA 4.0 and item-specific original article rights/attribution.
See [FLORES source](https://github.com/facebookresearch/flores),
original verified [fixture notice](../../tests/fixtures/NOTICE.md)
and [G0-04 evidence](G0-04.md). The source manifest establishes
three exact article mappings and licenses, **not all new candidate
rows**. Before any new audio retrieval, verify each candidate row
against original fixed FLORES text/edition/license and source
attribution, no music, private/sensitive content, unverified license
or unsupported commercial/derivative restrictions. Retain evidence
digests and precise attribution; new textual/audio derivatives do not
become Apache-2.0. Review recorded speech against script after
separate authorized acquisition, native Cantonese reviewer/script
guidelines, boundary annotations independently verified at the
SDK's actual timed unit granularity. No fabricated clean/noisy
labels or word/character timestamps. If a candidate's provenance
or rights cannot be established, exclude it with documented reason
and versioned selection review, not retrospective test replacement.

## Practical small candidate selection (not acquired/cleared)

From existing exact dev metadata only, fixed deterministic selector
`tinyasr-kmp-g2-06-prereg-calibration-v1`:
locale order en, zh, yue; rank by SHA256 of canonical JSON
(seed, locale, exact raw TSV row SHA); choose first four eligible
distinct source sentence IDs per duration bin, one row per source
sentence across the three languages and no duplicate raw or
source-normalized UTF-8 digest across distinct rows (same hash domain)
or scoring text hashes. Exclude all three prior historical speech sentence IDs
across languages. Total **36** unreviewed candidates, 12/language.
No current holdout items or selection on ASR output. Source raw
transcript remains in the existing metadata in scratch; metadata
plan emits **only** public source row/member locators, item/reference
digests, estimated frame count and explicit null/missing speaker,
session, audio/PCM hash, time and unmeasured condition/rights.
All candidate references are SOURCE_SCRIPT_NOT_AUDIO_VERIFIED.
Rights PENDING_ITEM_REVIEW for each. This is read-speech calibration
preparation, not a representative noisy/clean quality trial.

| Selected metadata candidates | Short / medium / long | Estimated canonical PCM bytes |
| --- | ---: | ---: |
| English | 4/4/4 | 8,678,400 |
| Mandarin | 4/4/4 | 8,751,360 |
| Cantonese | 4/4/4 | 8,463,360 |
| Total | 12/12/12 | 25,893,120 (about 404.58s) |

The 36 locators and exact digest list reproduce locally from pinned
metadata. Actual two deterministic metadata-only runs: plan JSON
40,162 bytes, SHA256
`079899f78510f3f7705c119f410c538b42b9d4a844763fccbdc1a7b21d590169`.
Only scratch file, not checked-in new corpus or raw source text.
No selected audio previously verified; no new model run in this PR.

### Bounded potential acquisition (not authorized)

Exact official pinned HF compressed size/declared LFS SHA256 per split.
The catalog is verified; candidate full archive byte digests are not.

| Locale | Dev bytes and SHA256 (potential later pilot) | Test bytes and SHA256 (untouched) |
| --- | --- | --- |
| en_us | 171,250,900 / `2658fda72f199e12676ecac9415094667a4e14e149b146e568ea00b2a2f0954c` | 289,851,356 / `d9c2e37b41aacd41bc283554a0a82b5476b36887049774ecb2819dcaaa55a356` |
| cmn_hans_cn | 217,347,747 / `3bc33212d5974eef7feb04bc4792458d6cd7e14ff10a1a24772f3c45ea87a822` | 525,346,466 / `09d19ad18f5d7e91076880807e866cd16abd924c7052b55f71cdae91714fc166` |
| yue_hant_hk | 205,691,507 / `7d4cd3a51507fb6a6d214b4e8ad79d383a487d6f5c870f3142bfe37bf005f03d` | 478,501,748 / `6b0b4c9c75d7bf27b5ac45ad3d86016e0f5a6a0d0d40516df3f6ad2c3febe940` |
| Total | **594,290,154 bytes** (~567 MiB) | **1,293,699,570 bytes**, not an acquisition proposal |

Pinned gzip tar is sequential; no verified random-access per-item
compressed source for this revision. A bounded prefix can extract
some items, but cannot prove entire LFS archive bytes, nor guarantee
all selected members are near prefix. Prefer, only after separate
authorization and item rights review, full compressed dev archive
size/hash verification in new scratch, then stream exactly the
reviewed 36 member allowlist (safe paths, no symlink or generic
extract, exact expected WAV format/frame counts and hashes after
decode). Never extract/store unrelated audio or test split. Proposed
download cap **594,290,154 bytes** total (no retry or re-download
without approval), scratch budget <=1.5 GB (compressed archives +
~25.9 MB PCM plus WAV and bounded headers/receipts; avoid unpacking
all dev audio ~796.8 MB PCM). Transfer time estimate assuming
10–50 Mbps sustained ~8–1.6 min; actual network/time unknown,
allow separate decoding/hash/manual rights review. No model
download: existing locked models could be reused only with
separate calibration execution approval. Project-owned scratch,
no network uploads/global cache or costs. User may authorize
only one staged archive at a time first (e.g. en 171,250,900 bytes);
still no verified speaker coverage or holdout claim.

## Alternative sources (metadata research, not selected)

Prefer official sources and permissions over unofficial mirrors.
Each candidate needs exact immutable revision/archive SHA, item
rights, speaker/session metadata audit, actual source split and
training-overlap review before new acquisition. Published aggregate
row/speaker counts are not counts in our candidate partition.

| Source and primary metadata | Useful coverage, rights and actual availability | Blocking caveats/budget |
| --- | --- | --- |
| [LibriSpeech SLR12](https://www.openslr.org/12?version=1), [source-specific integration schema](https://www.tensorflow.org/datasets/catalog/librispeech) | CC BY 4.0 English audiobooks from explicitly described public-domain book sources; dev/test clean/other, official integration schema has speaker/chapter IDs, transcript, 2,703/2,620 dev/test clean rows and 2,864/2,939 other. | Approx advertised dev-clean 337 MB, test-clean 346 MB, dev-other 314 MB/test-other 328 MB. No actual subset unique speaker/chapter counts or source rights audited here, check book-level rights and distinct group hashes; chapter is a source group, not verified recording session. "Other" is challenging read speech, not a verified controlled-noise label. No real human time annotation supplied by these counts. |
| [AISHELL-1 SLR33](https://www.openslr.org/33/) | Mandarin, 400 invited people, quiet indoor, professional transcripts, published Apache-2.0; public supplementary speaker metadata (1.2 MiB), main archive ~14.5 GiB. | Publisher describes academic use even though license is Apache-2.0: verify actual audio/text license and terms before commercial SDK calibration. Speaker counts in intended splits/session and archive content unknown. No large download proposal; metadata first. |
| [Common Voice current 28.0 release](https://github.com/common-voice/cv-dataset/blob/main/datasets/scripted-speech/CHANGELOG.md), [released clip schema](https://github.com/common-voice/cv-dataset/blob/main/datasets/scripted-speech/README.md), [official corpus listing](https://commonvoice.mozilla.org/mau/datasets) | CC0 scripted speech listings for Cantonese `yue` and Chinese (Hong Kong) `zh-HK` separately; source schema contributor pseudonymous client ID, sentence ID, dev/test/train, duration table, optional variants; do not mistake contributor ID for verified human speaker identity or infer session/age/acoustic label. | Observed 27.0 listing approx 5.99 GB yue / 3.43 GB zh-HK; **28.0 corrects validation-vote issues including yue**, prefer its fixed 2026-12-04 cutoff (released 2026-12-14); exact 28 file size/hash/live access/selected validated contributor counts not verified. Review access/terms and any account requirement (no account action authorized), never disclose or re-identify contributors. No verified speaker/session-disjoint Cantonese holdout found from current metadata. |
| [AMI meeting corpus](https://groups.inf.ed.ac.uk/ami/corpus/), [license](https://groups.inf.ed.ac.uk/ami/corpus/license.shtml), [downloads](https://groups.inf.ed.ac.uk/ami/download/), [annotation overview](https://groups.inf.ed.ac.uk/ami/corpus/overview.shtml) | English meetings (~100h), CC BY4.0 audio/annotations, manual orthographic transcript per speaker and meeting IDs; manual annotation pack v1.6.2 ~22 MB. | Word times are **forced alignment**, not independent hand timing truth. Only audio releases if approved, never video/biometric signals. Separate meeting/participant isolation, checked single-speaker segments and privacy review; full speaker/selected audio counts and sizes unverified. |
| [AISHELL-4 SLR111](https://www.openslr.org/111) | Mandarin actual meetings/noise/overlap, 211 sessions (4–8 speakers each), transcripts and speaker voice activity, CC BY-SA4.0. | Multichannel source requires explicit supported mono segment selection; do not confuse speaker occurrence per meeting with unique speakers across splits. Test archive ~4.9 GiB, train-room archives 6.6/23.7/13.2 GiB; no small verified subset or human word-level labels established. |
| [ESC-50 official](https://github.com/karolpiczak/ESC-50), [metadata](https://github.com/karolpiczak/ESC-50/blob/master/meta/esc50.csv) | ESC-10 subset expressly CC BY, per-clip ORIGINAL source ID/fold and attribution file; potential 5s environmental non-speech. Whole ESC-50 CC BY-NC, not eligible as broad corpus. | No download of whole ~600 MB mixed-license archive. Require fixed revision, exact list of eligible ESC-10 item rights, distinct source groups, verified non-speech/no music/no private content; actual count of qualifying clips not verified. If approved, 100 selected 5s mono16k f32 ~32 MB decoded, source WAV size estimate ~44.1 MB (44.1kHz mono 16-bit assumption, verify actual). Synthetic silence/noise stress alone cannot count as 100 independent real no-speech clips. |

Excluded for now: [WSYue-ASR-eval](https://huggingface.co/datasets/ASLP-lab/WSYue-ASR-eval)
is explicitly CC BY-NC 4.0; large WenetSpeech-Yue sources include
machine-created labels and broad web media, not automatic human
truth or cleared audio. [HKCanCor](https://github.com/fcbond/hkcancor)
transcriptions have CC BY terms but full audio is not released.
[MagicData RAMC](https://openslr.org/123) is CC BY-NC-ND and ~14.4
GiB, not acceptable for broad SDK corpus derivatives. [MUSAN](https://openslr.org/17/)
mixed music/speech/noise archive is not appropriate to fetch; no
music retrieval, even if the corpus-level license appears permissive.
[FSD50K](https://zenodo.org/records/4060432) has per-item varied
license and sound classes; metadata-only alternative if individually
verified and screened. Actual conversational Cantonese and
independently annotated time/no-speech cohort still a source blocker.

## Versioned prospective manifest and local structural validation

New [corpus_prereg.py](../../spikes/g2-06-android-runtime/corpus_prereg.py)
uses Python stdlib and prior quality/strict validation utilities.
Two **different** forms:

1. `METADATA_CANDIDATES_ONLY` from exact FLEURS API/card/dev TSV
   pins. No actual speech or holdout claim; cannot be submitted as
   an observed trace manifest or as a different input form.
2. `DECLARED_PREREG_DRAFT_ONLY`, schema integer 1, version tag,
   sources and items. Prospective local records only. Exact fields
   are `SOURCE_KEYS` and `ROW_KEYS` in code, with no raw personal
   identifiers, audio, transcript or free-form labels. Source ID
   public dataset label, immutable revision 40/64-hex SHA (for
   archive-only sources, independently pinned content revision),
   metadata/license evidence hashes and stable declared identity
   namespace. Each item hash identity, source revision/split,
   partition calibration/holdout, explicit language/frames,
   source-group/parallel text/speaker/session stable opaque HMAC
   or independently documented pseudonymous key, source audio/
   canonical PCM digests, allowed item audio/text licenses, rights/
   public-content human review evidence hashes, raw/source-normalized/
   metric-normalized reference hashes and explicit kind (missing,
   source script, human-reviewed, synthetic-empty), reference
   evidence digest, condition and evidence, time kind and annotation
   digest (unknown null; no claim). Keep the private mapping and review
   records local. No collecting demographics/identifying speakers.
   Never assign keys using a different salt per partition. Speaker key
   is not actual independently verified human identity by itself.

Strict duplicate keys/unknown fields, immutable revision, content/
item hashes, missing provenance or invented labels, restrictive
license, and duplicate canonical source metadata declarations
(including a renamed source, conflicting identity domain, license
or revision for the same metadata bytes) rejected.
Dedup exact audio/PCM/item hashes and speech UTF-8 raw/source-normalized
text globally in one hash domain across distinct rows (same-row raw
and normalized may legitimately equal); scoring text and parallel
group dedup remain separate. Reject known empty raw/source-normalized
and empty scoring digest for speech. Source group/speaker/session keys
scoped to the same identity domain and no cross-partition overlap;
no pseudo-disjoint claim when calibration or holdout lacks keys.
Prospective holdout requires a declared calibration partition and
test split; calibration may only be dev/train/other, never test.
This structural rule is not permission to acquire non-dev sources;
the present FLEURS pilot is dev-only. Require complete
source/group/rights/content/condition hashes, human-reviewed speech transcript and speaker/
session/parallel keys in **both partitions**, one independently
audited identity namespace (otherwise reject unknown cross-domain
overlap). No-speech needs separate source group, condition and
rights evidence, no invented speech transcript. Missing annotation
remains explicitly missing, cannot pass a timing gate. The current
FLEURS metadata-only candidates intentionally cannot satisfy this
holdout check. These checks prove only structure, declared key
relationships and hash equality, not real independent provenance,
rights, audio, speakers, condition, transcript or holdout. A
reviewer must inspect actual evidence separately. No threshold
evaluation or runtime receipt is possible from this helper.

`--validate-draft` emits a structure-only receipt with manifest
hash, declared partition/language/sample/frame/known speaker/session
key and missing metadata counts, explicitly NOT_VERIFIED and
NOT_EVALUATED. No raw identity/transcript values. The draft local
`draft_text_score` adapter requires calibration-only declared
human-review/item rights/audio/PCM hashes, source raw and normalized
reference hashes and recomputed scoring hash, rejects empty punctuation-normalized
speech or any zero primary reference-token denominator, reuses exact v1
quality scoring; no holdout output, timing, run identity or
formal acceptance from this text-only function. Synthetic tests
do not qualify a new source or device.

## Actual commands and recommendation

Python3.14.7, fresh scratch, network denied, existing pinned G0
metadata paths supplied explicitly:

```sh
cd spikes/g2-06-android-runtime
work=$(mktemp -d /tmp/tinyasr-prereg.XXXXXX)
python3 corpus_prereg.py --api "$existing/fleurs-pinned.json" \\
    --card "$existing/fleurs-card.md" --tsv-dir "$existing" \\
    --output "$work/metadata-plan.json"
python3 -m unittest discover -s . -p 'test_*.py'
```

Actual metadata selection/report repeats byte-identical
`079899f78510f3f7705c119f410c538b42b9d4a844763fccbdc1a7b21d590169`;
initial full spike tests 47/47. Independent review found structural
bypasses (test as calibration, holdout-only, empty speech scoring,
cross-field UTF-8 text duplication and source metadata aliasing).
Corrected all with deterministic tests. Corrected actual full spike
tests **52/52** (13 new synthetic metadata/manifest/CLI/text-scoring
tests, 39 prior); network-denied candidate plan remains byte-identical. Synthetic proof covers deterministic
stratification, duplicate/unsafe/literal quoted TSV, missing source/
speaker/condition/timing/rights fields, restrictive license, invalid
identity, duplicate audio/text hashes, cross-split/group/session/
speaker overlap, cross-domain uncertainty, synthetic empty reference,
raw + supplied normalized scoring hash mismatch, no holdout scoring,
duplicate JSON fields and explicit blocked receipt. No new source
audio, weights, personal data or actual inference. Historical prior
metric evidence unchanged; actual current calibration is
NOT_MEASURED.

**Next narrow owner decision:** authorize only per-candidate source
rights/content review and the bounded FLEURS dev-only acquisition
above after clean rights audit, with explicit total cap and isolated
scratch. Can start one language first to contain transfer. Do not
download test archive, Common Voice or alternative sources, start
accounts or collect microphones. Separate actual calibration execution/
review, verified speaker/session-rich corpus acquisition plan and
formal holdout/threshold decision must follow. Until then no
quality acceptance, physical/x86 runtime or dependent work unblocked.
