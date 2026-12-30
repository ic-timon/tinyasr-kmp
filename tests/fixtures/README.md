# G0-04 short offline reference fixtures

Three public FLEURS read-speech WAVs are pinned to exact source members and
licensing/attribution records in [manifest.json](manifest.json) and
[NOTICE.md](NOTICE.md). The WAV files are unchanged IEEE float32 mono 16 kHz
recordings. The independent [model probe](probe_models.py) reports model
language codes from the actual upstream parser, not from filenames.

| ID | Duration | Exact recognition code | Pinned model file |
|---|---:|---|---|
| zh | 5.58 s | `zh-Hans` | `zh.tzf.gz` |
| en | 7.54 s | `en` | `en-es-it-pt.tzf.gz` |
| yue | 4.92 s | `yue` | `yue.tzf.gz` |
| silence | 2.00 s | No language label; caller chooses explicit language if required | No additional model |

The Mandarin pack reports `zh-Hans,zh-Hant`; this fixture is Simplified
Chinese. The Cantonese HK fixture uses Traditional written reference text
as supplied by FLEURS; no claim about colloquial Cantonese or code-switching.
No ASR accuracy, actual inference or VAD thresholds were measured in G0-04.

## Offline preparation and checks (no Cargo, model or internet required)

From repository root with Python 3:

```sh
work="$(mktemp -d)"
python3 tests/fixtures/prepare.py --output "$work/first"
python3 tests/fixtures/prepare.py --output "$work/second"
for file in "$work"/first/*.f32le; do
  cmp "$file" "$work/second/${file##*/}"
done
python3 -m unittest discover -s tests/fixtures -p 'test_*.py' -v
```

Use `first/zh.f32le`, `en.f32le`, `yue.f32le`, `silence.f32le`
with the 16,000 Hz mono Float32 contract. Each `.f32le` contains **raw
little-endian IEEE-754 binary32 samples**, no WAV header, frame count and
expected byte size/SHA-256 in the manifest. Format/range is verified
strictly; the script does not resample, clamp, normalize, decode codecs,
or touch devices. Read the matching raw/normalized reference from the
manifest rather than inferring it from the model. Future CER/WER text
normalization needs its own explicit rule. The 2 s silence is generated
deterministically from positive zero bits.

## Optional independent source provenance re-fetch (no full audio archive)

```sh
python3 tests/fixtures/fetch_fleurs.py --output "$work/recovered"
for file in "$work"/recovered/*.wav; do
  cmp "$file" "tests/fixtures/audio/${file##*/}"
done
```

This reads the exact pinned Google FLEURS revision card/TSV and bounded
HTTP ranges no larger than 16 MiB per archive, and extracts **only** the
specified WAV members. It checks metadata LFS digests recorded by HF
(note: the full archive is not downloaded or local-hash verified), exact
TSV row digest/fields, and actual selected WAV bytes. It does not persist
other audio or overwrite repository files.

## Optional local model parser verification

With the verified G0-02 source and local model cache (no network used by
this probe), run:

```sh
python3 tests/fixtures/probe_models.py \
  --source /path/to/pinned/tinyasr-source \
  --models /path/to/verified/compressed-models \
  --output "$work/model-probe"
```

Paths must be a pinned source Git checkout with the tracked source files
available, and a local directory containing the original HF compressed
`en-es-it-pt.tzf.gz`, `zh.tzf.gz`, `yue.tzf.gz`,
`silero_vad.onnx.gz` (see [upstream.lock](../../upstream.lock)).
The probe verifies source and compressed/decoded SHA-256, then uses
`Models::load_file` and `langs()` with a Cargo offline path dependency.
The expected result is:
```text
API=10
en-es-it-pt.tzf   en,es,it,pt
zh.tzf            zh-Hans,zh-Hant
yue.tzf           yue
```
It does not create a session, supply PCM, or run inference. No model weights
are committed. If needed, follow the pinned download/source instructions in
[G0-02 evidence](../../docs/evidence/G0-02.md), only the four selected files
are required here.

Do not distribute these fixture files as part of SDK runtime artifacts.
If explicitly redistributing fixtures, preserve [NOTICE.md](NOTICE.md) and
the data-specific licenses, including underlying ShareAlike obligations;
no claim to speaker identity, endorsement or training consent is made.
