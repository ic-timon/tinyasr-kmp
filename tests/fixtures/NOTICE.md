# Dataset-specific license and attribution notice

The three short WAV files under `audio/` are selected original, unchanged
recordings from [Google FLEURS](https://huggingface.co/datasets/google/fleurs)
at [revision 70bb2e84b976b7e960aa89f1c648e09c59f894dd](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd).
The [pinned dataset card](https://huggingface.co/datasets/google/fleurs/blob/70bb2e84b976b7e960aa89f1c648e09c59f894dd/README.md)
declares CC BY 4.0 and its read-speech purpose. The references (both raw and
normalized) are the corresponding upstream TSV entries, unchanged.

**Recording/data attribution:** Google FLEURS authors and contributors;
Conneau, Alexis; Ma, Min; Khanuja, Simran; Zhang, Yu; Axelrod, Vera;
Dalmia, Siddharth; Riesa, Jason; Rivera, Clara; Bapna, Ankur.
*FLEURS: Few-shot Learning Evaluation of Universal Representations of Speech*
(2022), [arXiv:2205.12446](https://arxiv.org/abs/2205.12446).
Creative Commons Attribution 4.0 International
([license/deed](https://creativecommons.org/licenses/by/4.0/),
[legal code copy (whitespace normalized)](licenses/CC-BY-4.0.txt)). The recording IDs,
locale, split, exact revision, member and source TSV hashes are individually
recorded in [manifest.json](manifest.json).

**Underlying text rights:** FLEURS uses translated FLORES-101 sentences.
The [historical official FLORES-101 README](https://github.com/facebookresearch/flores/blob/5469e70fc8846bc1b8b27499bdd5e0fb5a55b8de/README.md)
and [license](https://github.com/facebookresearch/flores/blob/5469e70fc8846bc1b8b27499bdd5e0fb5a55b8de/LICENSE)
declare Creative Commons Attribution-ShareAlike 4.0 International
([deed](https://creativecommons.org/licenses/by-sa/4.0/),
[license copy (whitespace normalized)](licenses/FLORES101-CC-BY-SA-4.0.txt)).
Attribute the FLORES-101 authors: Goyal, Naman; Gao, Cynthia;
Chaudhary, Vishrav; Chen, Peng-Jen; Wenzek, Guillaume; Ju, Da;
Krishnan, Sanjana; Ranzato, Marc'Aurelio; Guzmán, Francisco;
Fan, Angela. *The FLORES-101 Evaluation Benchmark for Low-Resource
and Multilingual Machine Translation* (2021),
[arXiv:2106.03193](https://arxiv.org/abs/2106.03193).

These three raw text references exactly match the original public
FLORES-101 archive entries (the manifest records the archive identity,
language, line numbers). The underlying sentences are credited in addition
to the independent FLEURS recordings:

| Fixture | Underlying text source and contributor credit | Article rights |
|---|---|---|
| zh | Wikinews contributors, [Amazon to buy smart doorbell startup Ring, verified historical revision 4391662](https://en.wikinews.org/w/index.php?title=Amazon_to_buy_smart_doorbell_startup_Ring&oldid=4391662) ([contributor history](https://en.wikinews.org/w/index.php?title=Amazon_to_buy_smart_doorbell_startup_Ring&action=history)), FLORES-101 `zho_simpl.devtest` line 7. | Original article text [CC BY 2.5](https://creativecommons.org/licenses/by/2.5/); FLORES translation CC BY-SA 4.0. |
| en | Wikinews contributors, [Car crashes into house in Suffolk, UK, seriously injuring man, verified historical revision 3355772](https://en.wikinews.org/w/index.php?title=Car_crashes_into_house_in_Suffolk%2C_UK%2C_seriously_injuring_man&oldid=3355772) ([contributor history](https://en.wikinews.org/w/index.php?title=Car_crashes_into_house_in_Suffolk%2C_UK%2C_seriously_injuring_man&action=history)), FLORES-101 `eng.devtest` line 282. | Original article text CC BY 2.5 under [Wikinews copyright policy](https://en.wikinews.org/wiki/Wikinews:Copyright); FLORES reference CC BY-SA 4.0. |
| yue | Wikivoyage contributors, [South Asian cuisine, verified historical revision 4176389](https://en.wikivoyage.org/w/index.php?title=South_Asian_cuisine&oldid=4176389) ([contributor history](https://en.wikivoyage.org/w/index.php?title=South_Asian_cuisine&action=history)), FLORES-101 `zho_trad.devtest` line 838. | Original article text CC BY-SA (current page links [4.0](https://creativecommons.org/licenses/by-sa/4.0/); respect legacy [3.0](https://creativecommons.org/licenses/by-sa/3.0/) rights where applicable); FLORES reference CC BY-SA 4.0. |

Only the corresponding sentence is represented, not the articles or other
material. The Wikimedia revision snapshots contain the exact parallel
English sentences and are attribution evidence, not an assertion that
these were the exact revision IDs used by the dataset collectors.

**Changes and ShareAlike:** Source WAV files are unmodified. The preparation
script extracts the IEEE float32 WAV data chunk without changing the sample
values; this is a technical format change only (no new mixing, trimming,
resampling or gain). Publisher-provided raw and normalized references are
unchanged. Retain the recording's CC BY 4.0 grant, the relevant underlying
article grants, and FLORES-101 CC BY-SA 4.0 for the underlying text
(including any future adapted text); do not relicense this corpus as
Apache-only. If adapt or redistribute the fixture materials, retain
attribution and original license links, identify changes and comply with
applicable ShareAlike requirements for adapted underlying text. These
dataset-specific license terms are not a license declaration for the SDK
code or the TinyASR models. No endorsement is claimed. No user/private
recordings, training corpus, or audio model weights are included.
The generated silence consists solely of zero-valued samples.
