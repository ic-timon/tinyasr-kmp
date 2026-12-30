#!/usr/bin/env python3
"""Copy a fixture MavenLocal group and test AAR relocation with metadata repair.

Candidate proof only. The original repository is unchanged, and nothing is
signed, deployed or published externally. Production integration needs review.
"""
import argparse
import hashlib
import json
import shutil
from pathlib import Path
from patch_aar import patch
from verify_publication import GROUP, ALGORITHMS, require, unique_object, verify


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    require(not args.destination.exists(), "destination already exists")
    verify(args.source)
    shutil.copytree(args.source / GROUP, args.destination / GROUP)
    group = args.destination / GROUP
    folder = group / "g0-bridge-android/0.0.1"
    aar = folder / "g0-bridge-android-0.0.1.aar"
    metadata = folder / "g0-bridge-android-0.0.1.module"
    pom = folder / "g0-bridge-android-0.0.1.pom"
    pom_before = pom.read_bytes()
    root_metadata = group / "g0-bridge/0.0.1/g0-bridge-0.0.1.module"
    root_before = root_metadata.read_bytes()
    payload, native_report = patch(aar)
    # Check repeatability before modifying the disposable copy.
    require(patch(aar)[0] == payload, "non-deterministic AAR repair")
    aar.write_bytes(payload)
    model = json.loads(metadata.read_text(), object_pairs_hook=unique_object)
    replaced = 0
    for variant in model["variants"]:
        for record in variant.get("files", []):
            if record["url"] != aar.name:
                continue
            replaced += 1
            record["size"] = len(payload)
            for algorithm in ALGORITHMS:
                if algorithm in record:
                    record[algorithm] = hashlib.new(algorithm, payload).hexdigest()
    require(replaced == 2, "expected Android API and runtime references")
    metadata.write_text(json.dumps(model, indent=2) + "\n")

    for artifact in (aar, metadata):
        for algorithm in ALGORITHMS:
            sidecar = Path(str(artifact) + "." + algorithm)
            if sidecar.exists():
                sidecar.write_text(hashlib.new(algorithm, artifact.read_bytes()).hexdigest() + "\n")
    require(pom.read_bytes() == pom_before, "unexpected POM rewrite")
    require(root_metadata.read_bytes() == root_before, "unexpected root metadata rewrite")
    verify(args.destination)
    manifest = args.destination / "SHA256SUMS"
    lines = []
    for path in sorted(group.rglob("*")):
        if path.is_file():
            lines.append(f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.relative_to(args.destination)}")
    manifest.write_text("\n".join(lines) + "\n")
    print(json.dumps({"candidate_aar_sha256": hashlib.sha256(payload).hexdigest(),
                      "updated_metadata_references": replaced, "jni": native_report}, indent=2))
    print("PASS: candidate metadata verifies; Android POM and root metadata unchanged; generated SHA256SUMS")


if __name__ == "__main__":
    main()
