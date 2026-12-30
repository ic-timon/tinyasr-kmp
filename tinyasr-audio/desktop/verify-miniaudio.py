#!/usr/bin/env python3
"""Verify exact official candidate files only; no downloads or device access."""
import argparse
import hashlib
import json
from pathlib import Path

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("source",type=Path)
a=p.parse_args()
lock=json.loads((Path(__file__).parent/"miniaudio-candidate.lock.json").read_text())
if not a.source.is_dir() or a.source.is_symlink():
    p.error("candidate must be an ordinary scratch directory")
for name,want in lock["files"].items():
    path=a.source/name
    if path.is_symlink() or not path.is_file() or path.stat().st_size!=want["size"]:
        p.error(f"missing/unsafe/wrong size: {name}")
    data=path.read_bytes()
    sha256=hashlib.sha256(data).hexdigest()
    blob=hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()
    if sha256!=want["sha256"] or blob!=want["git_blob"]:
        p.error(f"candidate SHA256/Git blob mismatch: {name}")
    print(name,len(data),sha256,blob)
print("PASS fixed miniaudio candidate",lock["commit"],"(scratch only)")
