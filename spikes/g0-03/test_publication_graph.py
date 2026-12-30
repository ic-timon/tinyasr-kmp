#!/usr/bin/env python3
"""Integration regression: actual producer repos, stage+merge graph rejection."""
import argparse
import contextlib
import hashlib
import io
import json
import shutil
from pathlib import Path

from package_adapters import merge, stage, sha
from verify_publication import GROUP, ROOT, VERSION, verify

ANDROID = "g0-bridge-android"
ROOT_REL = GROUP / ROOT / VERSION / f"{ROOT}-{VERSION}.module"
LEAF_REL = GROUP / ANDROID / VERSION / f"{ANDROID}-{VERSION}.module"


def variant(doc, name):
    return next(v for v in doc["variants"] if v["name"] == name)


def remove_redirects(doc, both=False):
    missing = {"androidApiElements-published"}
    if both:
        missing.add("androidRuntimeElements-published")
    doc["variants"] = [v for v in doc["variants"] if v["name"] not in missing]


def wrong_target(doc):
    variant(doc, "androidApiElements-published")["available-at"] = (
        variant(doc, "jvmApiElements-published")["available-at"].copy())


def wrong_attributes(doc):
    variant(doc, "androidRuntimeElements-published")["attributes"]["org.gradle.usage"] = "java-api"


def missing_leaf_ref(doc):
    variant(doc, "androidRuntimeElements-published")["files"] = []


def wrong_leaf_ref(doc):
    variant(doc, "androidApiElements-published")["files"][0]["url"] = (
        f"{ANDROID}-{VERSION}-javadoc.jar")


def missing_leaf_variant(doc):
    doc["variants"] = [v for v in doc["variants"] if v["name"] != "androidApiElements-published"]


def wrong_leaf_parent(doc):
    doc["component"]["url"] = "../../g0-bridge-jvm/0.0.1/g0-bridge-jvm-0.0.1.module"


CASES = (
    ("missing-one-redirect", ROOT_REL, remove_redirects),
    ("missing-both-redirects", ROOT_REL, lambda doc: remove_redirects(doc, True)),
    ("wrong-semantic-target", ROOT_REL, wrong_target),
    ("wrong-attributes", ROOT_REL, wrong_attributes),
    ("missing-leaf-ref", LEAF_REL, missing_leaf_ref),
    ("wrong-leaf-ref", LEAF_REL, wrong_leaf_ref),
    ("missing-leaf-variant", LEAF_REL, missing_leaf_variant),
    ("wrong-leaf-parent", LEAF_REL, wrong_leaf_parent),
)


def mutate(directory, relative, edit):
    path = directory / relative
    doc = json.loads(path.read_bytes())
    edit(doc)
    data = (json.dumps(doc, indent=2) + "\n").encode()
    path.write_bytes(data)
    # If source has checksum sidecars, repair them to isolate graph failure.
    for algorithm in ("md5", "sha1", "sha256", "sha512"):
        checksum = Path(str(path) + "." + algorithm)
        if checksum.is_file():
            checksum.write_text(hashlib.new(algorithm, data).hexdigest() + "\n")
    return data


def reject(action, output, label):
    try:
        with contextlib.redirect_stdout(io.StringIO()):
            action()
    except ValueError as ex:
        if (output / "SHA256SUMS").exists() or (output / "slice.json").exists():
            raise AssertionError(f"{label}: emitted success marker") from ex
        print(f"PASS rejected {label}: {ex}")
    else:
        raise AssertionError(f"{label}: unexpectedly accepted")


def run(first, second, work):
    if work.exists():
        raise ValueError("test output already exists")
    work.mkdir(parents=True)
    roles = {"common": first, "android": second, "macos-arm64": first,
             "desktop-macos-arm64": second, "web": first}
    dirs = {}
    with contextlib.redirect_stdout(io.StringIO()):
        for role, repo in roles.items():
            dirs[role] = work / role
            stage(repo, dirs[role], role)
        for name in ("final-a", "final-b"):
            merge(list(dirs.values()), work / name)
            verify(work / name)
    result = []
    for name in ("final-a", "final-b"):
        root = work / name
        checksums = (root / "SHA256SUMS").read_bytes()
        for line in checksums.decode().splitlines():
            digest, file = line.split("  ", 1)
            assert sha((root / file).read_bytes()) == digest
        result.append({str(p.relative_to(root)): sha(p.read_bytes())
                       for p in root.rglob("*") if p.is_file()})
    assert result[0] == result[1]
    print(f"PASS two real assemblies identical ({len(result[0])} files including marker)")
    for name, relative, edit in CASES:
        role = "common" if relative == ROOT_REL else "android"
        # Reproduce reviewer scenario: invalid metadata was present BEFORE
        # stage, so a generated manifest would otherwise bless invalid input.
        source = work / f"source-{name}"
        shutil.copytree(first if role == "common" else second, source)
        mutate(source, relative, edit)
        out = work / f"stage-rejected-{name}"
        reject(lambda: stage(source, out, role), out, f"stage {name}")
        # Also simulate a stage whose manifest matches defective bytes. Merge
        # must independently enforce graph contract, not trust upstream stage.
        altered = work / f"slice-{name}"
        shutil.copytree(dirs[role], altered)
        content = mutate(altered, relative, edit)
        manifest = altered / "slice.json"
        model = json.loads(manifest.read_bytes())
        model["files"][str(relative)] = sha(content)
        manifest.write_text(json.dumps(model, indent=2) + "\n")
        out = work / f"merge-rejected-{name}"
        inputs = [altered if owner == role else path for owner, path in dirs.items()]
        reject(lambda: merge(inputs, out), out, f"merge {name}")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("first", type=Path)
    cli.add_argument("second", type=Path)
    cli.add_argument("work", type=Path)
    args = cli.parse_args()
    run(args.first, args.second, args.work)
