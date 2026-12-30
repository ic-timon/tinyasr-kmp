#!/usr/bin/env python3
"""Prepare only already authorized G0 model cache and pinned speech fixtures."""
import argparse
import gzip
import hashlib
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MODELS = ("en-es-it-pt.tzf.gz", "zh.tzf.gz", "yue.tzf.gz", "silero_vad.onnx.gz", "tinylid.bin.gz", "tinypar.tpar.gz")


def verify(data, want):
    if len(data) != want["size"] or hashlib.sha256(data).hexdigest() != want["sha256"]:
        raise ValueError("pinned compressed/decoded model hash mismatch")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--models", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    lock = json.loads((ROOT/"upstream.lock").read_text())["models"]["runtime"]
    # Real standard-UTF8 path (BMP and supplementary) exercises JNI path
    # encoding without modifying or copying any user-owned data.
    args.output.mkdir()
    model_dir = args.output/"models-粵語🙂"
    model_dir.mkdir()
    for name in MODELS:
        entry = lock["models/"+name]
        compressed = (args.models/name).read_bytes()
        verify(compressed, entry["hf_lfs"])
        decoded = gzip.decompress(compressed)
        verify(decoded, entry["verified_bytes"]["decoded"])
        (model_dir/name.removesuffix(".gz")).write_bytes(decoded)
        print("verified", name, hashlib.sha256(decoded).hexdigest(), flush=True)
    subprocess.run([sys.executable, str(ROOT/"tests/fixtures/prepare.py"), "--output", str(args.output/"pcm")], check=True)


if __name__ == "__main__":
    main()
