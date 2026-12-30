#!/usr/bin/env python3
"""Compare two independently published local fixture repositories; never overwrite."""
import argparse
import hashlib
from pathlib import Path
from verify_publication import GROUP, verify, require


def manifests(repo):
    group = repo / GROUP
    return {f.relative_to(group): hashlib.sha256(f.read_bytes()).hexdigest()
            for f in group.rglob("*") if f.is_file()
            and f.suffix in (".jar", ".aar", ".klib", ".module", ".pom", ".json")}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path)
    parser.add_argument("second", type=Path)
    args = parser.parse_args()
    verify(args.first)
    verify(args.second)
    a, b = manifests(args.first), manifests(args.second)
    require(a.keys() == b.keys(), "publication coordinate/file sets differ")
    different = []
    for file in sorted(a):
        if a[file] != b[file]:
            different.append(file)
            print(f"DIFF {file}\n  first  {a[file]}\n  second {b[file]}")
    print(f"Same host repeat: {len(a) - len(different)} identical files, {len(different)} different files")
    if different:
        print("NOT BIT-REPRODUCIBLE: never blindly overwrite duplicates or merge host outputs")
