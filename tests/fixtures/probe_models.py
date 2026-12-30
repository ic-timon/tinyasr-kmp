#!/usr/bin/env python3
"""Recheck selected G0 model packs and ask the pinned Rust parser for actual language codes.

Reads only an authorized local model cache and pinned source checkout.
Does not create a recognition session, read audio, or download weights.
"""
import argparse
import gzip
import json
from pathlib import Path
import subprocess

from prepare import require, verified_identity

ROOT = Path(__file__).resolve().parent
LOCK = ROOT.parents[1] / "upstream.lock"
ASR_FILES = ("en-es-it-pt.tzf.gz", "zh.tzf.gz", "yue.tzf.gz")
VAD = "silero_vad.onnx.gz"


def git(source, *args):
    return subprocess.check_output(["git", "-C", str(source), *args], text=True).strip()


def run(source, models, output, lock, manifest):
    require(not output.exists(), "output directory already exists")
    source_lock = lock["source"]
    require(git(source, "rev-parse", "HEAD") == source_lock["commit"], "wrong source commit")
    require(git(source, "rev-parse", "HEAD^{tree}") == source_lock["tree"], "wrong source tree")
    # Match the actual source bytes too: the Git commit alone does not prove a clean working tree.
    for name, expected in source_lock["source_files"].items():
        verified_identity((source / name).read_bytes(), expected, f"source {name}")
    require(source_lock["c_api_version"] == 10, "unexpected source ABI")
    model_lock = lock["models"]
    require(manifest["models"]["revision"] == model_lock["revision"],
            "manifest model revision differs from upstream.lock")
    expected_models = manifest["models"]["packs"]
    require(set(expected_models) == set(ASR_FILES) | {VAD}, "unexpected selected packs")

    cache = output / "decoded"
    project = output / "probe"
    cache.mkdir(parents=True)
    (project / "src").mkdir(parents=True)
    for name in (*ASR_FILES, VAD):
        entry = model_lock["runtime"]["models/" + name]
        observed = expected_models[name]
        require(observed["hf_lfs"] == entry["hf_lfs"], name + ": catalog mismatch")
        require(observed["decoded"] == entry["verified_bytes"]["decoded"], name + ": decoded record mismatch")
        require(observed["format"] == entry["verified_bytes"]["format"], name + ": format record mismatch")
        compressed = (models / name).read_bytes()
        verified_identity(compressed, entry["hf_lfs"], name)
        decoded = gzip.decompress(compressed)
        verified_identity(decoded, observed["decoded"], name + " decoded")
        require(decoded[:8].hex() == entry["verified_bytes"]["first_8_bytes_hex"], name + ": header mismatch")
        (cache / name.removesuffix(".gz")).write_bytes(decoded)
        print(f"PASS: {name}: {observed['format']} compressed and decoded hashes")

    # The local Cargo graph contains only the pinned source. Use the public
    # Models::load_file/langs API so metadata codes are not guessed from paths.
    (project / "Cargo.toml").write_text(
        '[package]\nname = "g0_model_probe"\nversion = "0.0.1"\nedition = "2024"\n'
        f'[dependencies]\ntinyasr = {{ path = {json.dumps(str(source.resolve()))} }}\n')
    (project / "src/main.rs").write_text('''
use std::path::Path;
fn main() {
    let path = std::env::args().nth(1).expect("verified decoded model directory");
    let dir = Path::new(&path);
    println!("API={}", tinyasr::version());
    for name in ["en-es-it-pt.tzf", "zh.tzf", "yue.tzf"] {
        let loaded = tinyasr::Models::load_file(dir.join(name), dir.join("silero_vad.onnx"))
            .expect("model parser");
        println!("{name}\\t{}", loaded.langs().join(","));
    }
}
''')
    result = subprocess.run(
        ["cargo", "run", "--manifest-path", str(project / "Cargo.toml"), "--offline", "--release",
         "--", str(cache.resolve())], check=True, text=True, stdout=subprocess.PIPE)
    actual = result.stdout.splitlines()
    expected = ["API=10"] + [
        name.removesuffix(".gz") + "\t" + ",".join(expected_models[name]["language_codes"])
        for name in ASR_FILES
    ]
    require(actual == expected, "actual model parser language codes differ from manifest")
    for fixture in manifest["speech"]:
        pack = fixture["model"]["pack"]
        code = fixture["model"]["language"]
        require(pack in ASR_FILES and code in expected_models[pack]["language_codes"],
                f"fixture {fixture['id']}: language code not in real model")
    print(result.stdout, end="")
    print("PASS: actual model parser and fixture language mapping; NO recognition or audio read")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("source", "models", "output"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--lock", type=Path, default=LOCK)
    parser.add_argument("--manifest", type=Path, default=ROOT / "manifest.json")
    args = parser.parse_args()
    run(args.source, args.models, args.output, json.loads(args.lock.read_text()),
        json.loads(args.manifest.read_text()))
