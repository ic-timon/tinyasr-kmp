#!/usr/bin/env python3
"""Verify G0-02 pinned source, Cargo graph, model catalog and sampled payloads.

No network access, model fetching, building, or writing. See docs/evidence/G0-02.md
for acquisition commands. Scope is identity and format, not inference or release.
"""
import argparse
import gzip
import hashlib
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def identity(data):
    return {"size": len(data), "sha256": hashlib.sha256(data).hexdigest()}


def git_blob(data):
    # Git SHA-1 object ID, not a substitute for SHA-256 content verification.
    return hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()


def verify_file(path, expected):
    data = path.read_bytes()
    require(identity(data) == {k: expected[k] for k in ("size", "sha256")}, f"size/SHA-256 mismatch: {path.name}")
    return data


def git(source, *args):
    return subprocess.check_output(["git", "-C", str(source), *args], text=True).strip()


def verify_cargo(source, lock, root_meta, wasm_meta):
    for key, metadata, cargo_lock in (
        ("root", root_meta, source / "Cargo.lock"),
        ("web_wasm", wasm_meta, source / "web/wasm/Cargo.lock"),
    ):
        expected = lock[key]
        verify_file(cargo_lock, expected["generated_lock"])
        document = json.loads(metadata.read_text())
        actual = []
        for package in document["packages"]:
            require(package["source"] is None, f"external Cargo package: {package['name']}")
            actual.append({
                "name": package["name"], "version": package["version"],
                "dependency_names": sorted(d["name"] for d in package["dependencies"]),
            })
            require(all(d["source"] is None for d in package["dependencies"]), "external Cargo dependency")
        require(sorted(actual, key=lambda p: p["name"]) ==
                sorted(expected["packages"], key=lambda p: p["name"]), f"{key}: Cargo graph mismatch")
        # Resolved graph must contain only the expected packages.
        nodes = document["resolve"]["nodes"]
        require(len(nodes) == len(actual), f"{key}: unexpected resolver node count")


def run(args, lock):
    require(lock["schema_version"] == 1, "unsupported lock schema")
    source, models = lock["source"], lock["models"]
    require(git(args.source, "rev-parse", "HEAD") == source["commit"], "source commit mismatch")
    require(git(args.source, "rev-parse", "HEAD^{tree}") == source["tree"], "source tree mismatch")
    tracked = [p for p in git(args.source, "ls-files").splitlines() if not p.startswith("models/")]
    require(set(tracked) == set(source["source_files"]), "source manifest path mismatch")
    for name, expected in source["source_files"].items():
        data = verify_file(args.source / name, expected)
        require(git_blob(data) == git(args.source, "rev-parse", f"HEAD:{name}"), f"source Git blob mismatch: {name}")
    verify_cargo(args.source, source["cargo_resolution"], args.cargo_root_metadata, args.cargo_wasm_metadata)
    print(f"PASS: source commit/tree, {len(tracked)} non-model files, offline Cargo graphs")

    meta = json.loads(args.hf_metadata.read_text())
    require(meta["id"] == "TelegramMessenger/TinyASR" and meta["sha"] == models["revision"], "HF revision/repository mismatch")
    require(meta["cardData"]["license"] == "apache-2.0", "HF license metadata mismatch")
    siblings = {entry["rfilename"]: entry for entry in meta["siblings"]}
    for name, path, expected in (
        ("README.md", args.hf_model_card, models["model_card"]),
        ("LICENSE", args.models / "LICENSE", models["license_file"]),
    ):
        data = verify_file(path, expected)
        require(git_blob(data) == expected["git_blob"] == siblings[name]["blobId"],
                f"HF {name} Git blob mismatch")
    runtime = models["runtime"]
    require({p for p in siblings if p.startswith("models/")} == set(runtime), "runtime catalog path mismatch")
    count = 0
    for name, entry in sorted(runtime.items()):
        declared, remote = entry["hf_lfs"], siblings[name]
        require(remote["size"] == remote["lfs"]["size"] == declared["size"] and
                remote["lfs"]["sha256"] == declared["sha256"] and
                remote["blobId"] == declared["git_pointer_blob"], f"HF catalog mismatch: {name}")
        require(git(args.source, "rev-parse", f"HEAD:{name}") == entry["github_source_blob"],
                f"GitHub model catalog mismatch: {name}")
        if "verified_bytes" not in entry:
            continue
        evidence = entry["verified_bytes"]
        basename = Path(name).name
        packed = verify_file(args.models / basename, declared)
        decoded = gzip.decompress(packed)  # Fully reads stream; checks gzip CRC and length.
        require(identity(decoded) == evidence["decoded"], f"decoded identity mismatch: {name}")
        require(decoded[:8].hex() == evidence["first_8_bytes_hex"], f"format prefix mismatch: {name}")
        github_bytes = packed if evidence["github_compressed_identical"] else verify_file(
            args.github_models / basename, evidence["github_compressed"])
        require(identity(github_bytes) == evidence["github_compressed"], f"GitHub compressed identity mismatch: {name}")
        require(git_blob(github_bytes) == entry["github_source_blob"], f"GitHub model blob mismatch: {name}")
        require(gzip.decompress(github_bytes) == decoded, f"cross-source decoded mismatch: {name}")
        require((packed == github_bytes) == evidence["github_compressed_identical"], f"compressed equality mismatch: {name}")
        if entry["kind"] == "vad":
            upstream = verify_file(args.silero_onnx, lock["external_licenses"]["silero-vad"]["matched_onnx"])
            require(decoded == upstream, "Silero official artifact content mismatch")
        print(f"PASS: {name} (HF SHA-256 / gzip / {evidence['format']} / GitHub decoded equality)")
        count += 1
    require(count == 6, "expected six sampled payloads")
    licenses = ROOT / "docs/third-party/licenses"
    verify_file(licenses / "tinyasr-source-Apache-2.0.txt", source["source_files"]["LICENSE"])
    verify_file(licenses / "tinyasr-models-Apache-2.0.txt", models["license_file"])
    verify_file(licenses / "silero-vad-MIT.txt", lock["external_licenses"]["silero-vad"]["license_file"])
    verify_file(licenses / "whisper-MIT.txt", lock["external_licenses"]["whisper"]["license_file"])
    print(f"PASS: {len(runtime)} pinned runtime catalog entries, {count} actual payloads; four license texts")
    print(f"NOT TESTED: {len(runtime) - count} metadata-only payloads; model parsing/inference; release eligibility")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--lock", type=Path, default=ROOT / "upstream.lock")
    for name in ("source", "models", "github-models", "hf-metadata", "hf-model-card",
                 "silero-onnx", "cargo-root-metadata", "cargo-wasm-metadata"):
        parser.add_argument("--" + name, type=Path, required=True)
    args = parser.parse_args()
    try:
        run(args, json.loads(args.lock.read_text()))
    except (OSError, ValueError, KeyError, subprocess.CalledProcessError, EOFError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
