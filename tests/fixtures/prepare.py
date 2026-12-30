#!/usr/bin/env python3
"""Verify and prepare the pinned G0 speech fixtures without any network or model inference."""
import argparse
import hashlib
import math
import struct
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parent


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def wav_float32_mono16k(raw):
    """Read a RIFF WAVE containing IEEE binary32 PCM. Do not resample or normalize."""
    require(len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WAVE",
            "not a little-endian RIFF/WAVE file")
    total = struct.unpack_from("<I", raw, 4)[0] + 8
    require(total == len(raw), "RIFF size mismatch")
    fmt, pcm, pos = None, None, 12
    while pos < total:
        require(pos + 8 <= total, "truncated RIFF chunk header")
        kind = raw[pos:pos + 4]
        size = struct.unpack_from("<I", raw, pos + 4)[0]
        start = pos + 8
        end = start + size
        padded = end + (size % 2)
        require(padded <= total, "truncated RIFF payload")
        if kind == b"fmt ":
            require(fmt is None and size >= 16, "duplicate or invalid fmt chunk")
            fmt = struct.unpack_from("<HHIIHH", raw, start)
        elif kind == b"data":
            require(pcm is None, "duplicate data chunk")
            pcm = raw[start:end]
        pos = padded
    require(fmt == (3, 1, 16000, 64000, 4, 32),
            "expected IEEE float32 mono 16 kHz RIFF/WAVE (format tag 3)")
    require(pcm is not None and len(pcm) > 0 and len(pcm) % 4 == 0, "invalid PCM frame count")
    peak, active, energy = 0.0, 0, 0.0
    for (v,) in struct.iter_unpack("<f", pcm):
        require(math.isfinite(v) and -1.0 <= v <= 1.0, "non-finite or out-of-range PCM sample")
        peak = max(peak, abs(v))
        active += int(v != 0.0)
        energy += v * v
    return pcm, {"sample_rate": 16000, "channels": 1, "format": "f32le",
                 "frames": len(pcm) // 4, "peak": peak, "nonzero_frames": active,
                 "rms": math.sqrt(energy / (len(pcm) // 4))}


def verified_identity(data, expected, label):
    require(len(data) == expected["size"] and sha256(data) == expected["sha256"],
            f"{label}: size/SHA-256 mismatch")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture-dir", type=Path, default=ROOT)
    parser.add_argument("--output", type=Path, required=True,
                        help="new directory for raw f32le outputs; refuse overwrite")
    args = parser.parse_args()
    verified = prepare(args.fixture_dir, args.output)
    print(f"PASS: {verified} speech fixtures and deterministic silence; no network")


def prepare(root, output):
    manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    require(manifest["schema_version"] == 1, "unsupported manifest schema")
    require(manifest["canonical_pcm"] == {"format": "f32le", "sample_rate": 16000, "channels": 1},
            "unsupported canonical PCM format")
    require(not output.exists(), "output directory already exists")
    require({f["id"] for f in manifest["speech"]} == {"zh", "en", "yue"} and
            len(manifest["speech"]) == 3, "expected three pinned speech fixtures")
    for license_name, entry in manifest["license_files"].items():
        p = (root / entry["filename"]).resolve()
        require(p.is_relative_to(root.resolve()), "invalid license path")
        verified_identity(p.read_bytes(), entry, license_name + " license text")
    results = {}
    for fixture in manifest["speech"]:
        name = fixture["id"]
        require(Path(name).name == name and name not in results, "invalid or duplicate fixture id")
        wav_path = (root / fixture["source_wav"]["filename"]).resolve()
        require(wav_path.is_relative_to(root.resolve()) and wav_path.name == name + ".wav",
                "invalid fixture path")
        raw = wav_path.read_bytes()
        verified_identity(raw, fixture["source_wav"], name + " source")
        pcm, observed = wav_float32_mono16k(raw)
        verified_identity(pcm, fixture["pcm"], name + " PCM")
        require(observed["frames"] == fixture["pcm"]["frames"], name + ": frame count mismatch")
        require(observed["frames"] == fixture["source"]["tsv_num_samples"], name + ": TSV frame mismatch")
        require(observed["nonzero_frames"] > 0, name + ": speech fixture is silent")
        # Selection-only signal sanity, not an ASR/VAD confidence threshold.
        require(observed["peak"] >= 0.05 and observed["rms"] >= 0.005,
                name + ": fixture fails positive-speech signal sanity")
        require(2 * 16000 <= observed["frames"] <= 8 * 16000, name + ": fixture outside short duration range")
        require(fixture["reference"]["raw"].strip() and fixture["reference"]["normalized"].strip(),
                name + ": missing reference")
        reference = fixture["reference"]
        observed_ref_hash = sha256((reference["raw"] + "\n" + reference["normalized"] + "\n").encode("utf-8"))
        require(observed_ref_hash == reference["utf8_sha256"], name + ": reference SHA-256 mismatch")
        model = fixture["model"]
        pack = manifest["models"]["packs"].get(model["pack"])
        require(pack and model["language"] in pack["language_codes"], name + ": invalid model language mapping")
        results[name] = pcm
        print(f"PASS: {name} {observed['frames']} mono frames; PCM SHA-256 {sha256(pcm)}")
    silence = manifest["silence"]
    require(silence["id"] not in results and Path(silence["id"]).name == silence["id"], "invalid silence id")
    require(silence["pcm"]["frames"] == 32000, "expected 2 s deterministic silence")
    raw_silence = b"\0" * (silence["pcm"]["frames"] * 4)
    verified_identity(raw_silence, silence["pcm"], "silence")
    require(silence["reference"]["raw"] == "" and silence["reference"]["normalized"] == "",
            "silence reference must be empty")
    results[silence["id"]] = raw_silence
    output.mkdir(parents=True)
    for name, data in sorted(results.items()):
        (output / (name + ".f32le")).write_bytes(data)
    return len(results) - 1


if __name__ == "__main__":
    main()
