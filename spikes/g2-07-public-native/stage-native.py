#!/usr/bin/env python3
"""Stage two actual Mac ARM64 KLIBs in a new local-only leaf locator."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import stat
import zipfile

ROOT = Path(__file__).resolve().parents[2]
GROUP = "org.tinyasr.g2check"
MODULE = "tinyasr-kmp-macosarm64"
VERSION = "0.0.1-g2-07-native"
BASENAME = f"{MODULE}-{VERSION}"
DEPS = (("org.jetbrains.kotlinx", "kotlinx-serialization-json", "1.11.0"),
        ("org.jetbrains.kotlinx", "kotlinx-coroutines-core", "1.10.2"),
        ("org.jetbrains.kotlin", "kotlin-stdlib", "2.5.0"))
ARCHIVE = "default/targets/macos_arm64/included/libtinyasr.a"


def need(condition, text):
    if not condition:
        raise ValueError(text)


def inspect(path, interop):
    need(path.is_file() and not path.is_symlink(), "expected actual regular KLIB")
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        need(len(names) == len(set(names)), "duplicate KLIB entry")
        need(all(not p.startswith("/") and "\\" not in p and ".." not in p.split("/")
                 and not stat.S_ISLNK(i.external_attr >> 16) and not i.flag_bits & 1
                 for p, i in zip(names, z.infolist())), "unsafe KLIB entry")
        manifest = dict(line.split("=", 1) for line in z.read("default/manifest").decode().splitlines())
        need(manifest["native_targets"] == "macos_arm64" and
             manifest["builtins_platform"] == "NATIVE" and manifest["compiler_version"] == "2.5.0",
             "KLIB platform/compiler mismatch")
        included = {n for n in names if "/included/" in n and not n.endswith("/")}
        if interop:
            need(manifest["interop"] == "true" and manifest["package"] == "io.github.ictimon.tinyasr.internal.capi"
                 and included == {ARCHIVE}, "wrong cinterop payload")
            records = json.loads((ROOT / "native-build/archive-attestations.json").read_text())["archives"]
            record = next(r["archive"] for r in records.values() if r["target"] == "macos-arm64")
            need(z.getinfo(ARCHIVE).file_size == record["size"], "archive size mismatch")
            with z.open(ARCHIVE) as f:
                need(hashlib.file_digest(f, "sha256").hexdigest() == record["sha256"], "unattested archive")
        else:
            need("interop" not in manifest and not included, "unexpected main KLIB native payload")
        return manifest


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--main", required=True, type=Path)
    p.add_argument("--interop", required=True, type=Path)
    p.add_argument("--repo", required=True, type=Path, help="new dedicated isolated repository")
    a = p.parse_args()
    need(not a.repo.exists() and not a.repo.is_symlink(), "new scratch repository required")
    main_manifest, interop = inspect(a.main, False), inspect(a.interop, True)
    need(interop["unique_name"] in main_manifest["depends"].split(), "missing cinterop dependency")
    a.repo.mkdir(mode=0o700)
    coordinate = a.repo / "org/tinyasr/g2check" / MODULE / VERSION
    coordinate.mkdir(parents=True)
    files = []
    for source, name in ((a.main, BASENAME + ".klib"), (a.interop, BASENAME + "-cinterop-tinyasr.klib")):
        dest = coordinate / name
        shutil.copyfile(source, dest)
        hashes = {}
        for method in ("sha1", "md5", "sha256"):
            with dest.open("rb") as f:
                hashes[method] = hashlib.file_digest(f, method).hexdigest()
        files.append({"name": name, "url": name, "size": dest.stat().st_size, **hashes})
    metadata = {"formatVersion": "1.1",
                "component": {"group": GROUP, "module": MODULE, "version": VERSION,
                              "attributes": {"org.gradle.status": "release"}},
                "variants": [{"name": "macosArm64ApiElements-published",
                              "attributes": {"artifactType": "org.jetbrains.kotlin.klib",
                                             "org.gradle.category": "library",
                                             "org.gradle.jvm.environment": "non-jvm",
                                             "org.gradle.usage": "kotlin-api",
                                             "org.jetbrains.kotlin.native.target": "macos_arm64",
                                             "org.jetbrains.kotlin.platform.type": "native"},
                              "dependencies": [{"group": g, "module": m, "version": {"requires": v}}
                                               for g, m, v in DEPS],
                              "files": files}]}
    (coordinate / (BASENAME + ".module")).write_text(json.dumps(metadata, indent=2) + "\n")
    pom = (f'<project xmlns="http://maven.apache.org/POM/4.0.0">'
           '<!-- do_not_remove: published-with-gradle-metadata -->'
           f"<modelVersion>4.0.0</modelVersion><groupId>{GROUP}</groupId><artifactId>{MODULE}</artifactId>"
           f"<version>{VERSION}</version><packaging>klib</packaging><dependencies>")
    for group, module, version in DEPS:
        name = module + "-macosarm64" if group == "org.jetbrains.kotlinx" else module
        pom += (f"<dependency><groupId>{group}</groupId><artifactId>{name}</artifactId>"
                f"<version>{version}</version><scope>runtime</scope></dependency>")
    pom += "</dependencies></project>\n"
    (coordinate / (BASENAME + ".pom")).write_text(pom)
    print("Verified local Native leaf locator only:", json.dumps(files, sort_keys=True))


if __name__ == "__main__":
    main()
