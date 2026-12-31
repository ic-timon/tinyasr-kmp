#!/usr/bin/env python3
"""Stage verified opt-in Native audio KLIBs for an ordinary local consumer."""
import argparse
import ctypes
import os
import hashlib
import json
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
GROUP = "org.tinyasr.g8check"
MODULE = "tinyasr-audio-macosarm64"
VERSION = "0.0.1-g8-native"
BASENAME = f"{MODULE}-{VERSION}"
CORE = ("org.tinyasr.g2check", "tinyasr-kmp-macosarm64", "0.0.1-g2-07-native")
DEPS = (CORE, ("org.jetbrains.kotlinx", "kotlinx-coroutines-core", "1.10.2"),
        ("org.jetbrains.kotlin", "kotlin-stdlib", "2.5.0"))
ARCHIVE = "default/targets/macos_arm64/included/libtinyasr-mac-capture.a"
EXCLUDED = "tc_create_fake tc_fake_push tc_start tc_status tc_read tc_seal tc_abort tc_close"


def need(condition, reason):
    if not condition:
        raise ValueError(reason)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def inspect(path, interop, archive):
    need(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= 32*1024*1024,
         "actual regular KLIB required")
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        need(len(names) == len(set(names)) and len(names) <= 10000 and
             sum(i.file_size for i in z.infolist()) <= 64*1024*1024, "invalid KLIB size/entries")
        need(all(not p.startswith("/") and "\\" not in p and ".." not in p.split("/")
                 and not stat.S_ISLNK(i.external_attr >> 16) and not i.flag_bits & 1
                 for p, i in zip(names, z.infolist())), "unsafe KLIB entry")
        manifest_rows = [line.split("=", 1) for line in z.read("default/manifest").decode().splitlines()]
        manifest = dict(manifest_rows)
        need(len(manifest) == len(manifest_rows), "duplicate KLIB manifest key")
        need(manifest["native_targets"] == "macos_arm64" and manifest["builtins_platform"] == "NATIVE" and
             manifest["compiler_version"] == "2.5.0", "KLIB platform/compiler mismatch")
        included = {n for n in names if "/included/" in n and not n.endswith("/")}
        if interop:
            need(manifest["interop"] == "true" and manifest["package"] == "io.github.ictimon.tinyasr.audio.capi" and
                 manifest["excludedFunctions"] == EXCLUDED and
                 manifest["linkerOpts"] == "-framework CoreFoundation -framework CoreAudio -framework AudioToolbox" and
                 included == {ARCHIVE}, "wrong cinterop payload/ABI")
            need(z.getinfo(ARCHIVE).file_size == archive["size"], "archive size mismatch")
            with z.open(ARCHIVE) as stream:
                need(hashlib.file_digest(stream, "sha256").hexdigest() == archive["sha256"],
                     "embedded archive differs from fresh verified build")
        else:
            need("interop" not in manifest and not included and
                 {"tinyasr-kmp", "tinyasr-kmp-cinterop-tinyasr"} <= set(manifest["depends"].split()),
                 "wrong main KLIB dependency/payload")
        return manifest


def stage(args):
    need(not args.repo.exists() and not args.repo.is_symlink() and args.repo.parent.is_dir(),
         "new local scratch repository required")
    # Rebuild from exact authorized source; do not let an editable producer
    # receipt attest a substituted static archive. No archive code executes.
    with tempfile.TemporaryDirectory(prefix="audio-static-verify-", dir=args.repo.parent) as td:
        work = Path(td)
        library = work / "library"
        subprocess.run([sys.executable, str(HERE / "build-static.py"), "--source", str(args.miniaudio),
                        "--library-dir", str(library), "--definition", str(work / "capture.def")], check=True)
        receipt = json.loads((library / "receipt.json").read_text())
        main = inspect(args.main, False, receipt)
        interop = inspect(args.interop, True, receipt)
        need(interop["unique_name"] in main["depends"].split(), "missing actual audio cinterop dependency")
    # The trusted core leaf has already been independently staged by its
    # existing attestation-aware helper; copy only that exact coordinate.
    group, module, version = CORE
    base = f"{module}-{version}"
    relative = Path(*group.split(".")) / module / version
    core = args.core_repo / relative
    files = {base + ext for ext in (".klib", "-cinterop-tinyasr.klib", ".module", ".pom")}
    need(core.is_dir() and not core.is_symlink() and {p.name for p in core.iterdir()} == files and
         all(p.is_file() and not p.is_symlink() for p in core.iterdir()), "verified local core coordinate required")
    with tempfile.TemporaryDirectory(prefix="audio-locator-", dir=args.repo.parent) as td:
        staged = Path(td) / "repo"
        # Regenerate the core locator from its verified KLIBs. Do not trust
        # copied editable POM/GMM/checksum records.
        subprocess.run([sys.executable, str(ROOT / "spikes/g2-07-public-native/stage-native.py"),
                        "--main", str(core / (base + ".klib")),
                        "--interop", str(core / (base + "-cinterop-tinyasr.klib")),
                        "--repo", str(staged)], check=True)
        coordinate = staged / Path(*GROUP.split(".")) / MODULE / VERSION
        coordinate.mkdir(parents=True)
        metadata_files = []
        for src, name in ((args.main, BASENAME + ".klib"), (args.interop, BASENAME + "-cinterop-capture.klib")):
            dest = coordinate / name
            shutil.copyfile(src, dest)
            hashes = {}
            for algorithm in ("sha1", "md5", "sha256"):
                with dest.open("rb") as stream:
                    hashes[algorithm] = hashlib.file_digest(stream, algorithm).hexdigest()
            metadata_files.append({"name": name, "url": name, "size": dest.stat().st_size, **hashes})
        fields = {"formatVersion": "1.1",
                  "component": {"group": GROUP, "module": MODULE, "version": VERSION,
                                "attributes": {"org.gradle.status": "release"}},
                  "variants": [{"name": "macosArm64ApiElements-published",
                                "attributes": {"artifactType": "org.jetbrains.kotlin.klib",
                                               "org.gradle.category": "library", "org.gradle.jvm.environment": "non-jvm",
                                               "org.gradle.usage": "kotlin-api",
                                               "org.jetbrains.kotlin.native.target": "macos_arm64",
                                               "org.jetbrains.kotlin.platform.type": "native"},
                                "dependencies": [{"group": g, "module": m, "version": {"requires": v}} for g,m,v in DEPS],
                                "files": metadata_files}]}
        (coordinate / (BASENAME + ".module")).write_text(json.dumps(fields, indent=2) + "\n")
        pom = ('<project xmlns="http://maven.apache.org/POM/4.0.0">'
               '<!-- do_not_remove: published-with-gradle-metadata -->'
               f"<modelVersion>4.0.0</modelVersion><groupId>{GROUP}</groupId><artifactId>{MODULE}</artifactId>"
               f"<version>{VERSION}</version><packaging>klib</packaging><dependencies>")
        for group, module, version in DEPS:
            name = module + "-macosarm64" if group == "org.jetbrains.kotlinx" else module
            pom += (f"<dependency><groupId>{group}</groupId><artifactId>{name}</artifactId>"
                    f"<version>{version}</version><scope>runtime</scope></dependency>")
        (coordinate / (BASENAME + ".pom")).write_text(pom + "</dependencies></project>\n")
        shutil.copyfile(ROOT / "LICENSE", coordinate / "LICENSE.txt")
        shutil.copyfile(ROOT / "docs/third-party/licenses/miniaudio-0.11.26-LICENSE.txt",
                        coordinate / "miniaudio-LICENSE.txt")
        (coordinate / "NOTICE.txt").write_text("miniaudio 0.11.26 MIT-0; LICENSE Copyright 2025 David Reid; "
                                             "header MIT-0 notice Copyright 2026 David Reid.\n")
        # Darwin exclusive same-parent rename makes the new local
        # locator visible only after all files/checks complete.
        lib = ctypes.CDLL(None, use_errno=True)
        lib.renamex_np.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint]
        lib.renamex_np.restype = ctypes.c_int
        if lib.renamex_np(os.fsencode(staged), os.fsencode(args.repo), 0x4) != 0:
            raise OSError(ctypes.get_errno(), "exclusive local locator rename failed")
    print("Verified local Native audio locator:", json.dumps(metadata_files, sort_keys=True))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("main", "interop", "miniaudio", "core-repo", "repo"):
        p.add_argument("--" + name, type=Path, required=True)
    a = p.parse_args()
    try:
        stage(a)
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError, zipfile.BadZipFile) as failure:
        print("Native audio stage failed:", failure, file=sys.stderr)
        return 1
    return 0

if __name__ == "__main__":
    sys.exit(main())
