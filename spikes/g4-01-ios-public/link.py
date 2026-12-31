#!/usr/bin/env python3
"""Compile/link ordinary public iOS consumer from staged leaf KLIBs; never run."""
import argparse
import hashlib
import importlib.util
import json
import shutil
import stat
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GROUP = "org.tinyasr.g4check"
VERSION = "0.0.1-g4-ios"
TARGETS = {"iosarm64": ("ios_arm64", "ios-arm64", 2),
           "iossimulatorarm64": ("ios_simulator_arm64", "ios-simulator-arm64", 7)}
RECEIPT = ROOT / "docs/evidence/G4-ios-maven-receipt.json"
ATTEST = ROOT / "native-build/apple-mobile-attestations.json"
sys.path.insert(0, str(ROOT/"native-build"))


def need(condition, reason):
    if not condition:
        raise ValueError(reason)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def inspect(path, target, interop, record):
    need(path.is_file() and not path.is_symlink(), "ordinary KLIB required")
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        need(len(names) == len(set(names)) and len(names) <= 10000 and
             sum(i.file_size for i in z.infolist()) <= 128*1024*1024, "invalid KLIB entries")
        need(all(not n.startswith("/") and "\\" not in n and ".." not in n.split("/")
                 and not stat.S_ISLNK(i.external_attr >> 16) and not i.flag_bits & 1
                 for n,i in zip(names,z.infolist())), "unsafe KLIB entry")
        rows = [line.split("=", 1) for line in z.read("default/manifest").decode().splitlines()]
        m = dict(rows)
        need(len(rows) == len(m) and m["native_targets"] == target and
             m["compiler_version"] == "2.5.0" and m["builtins_platform"] == "NATIVE", "wrong KLIB platform")
        included = {n for n in names if "/included/" in n and not n.endswith("/")}
        if interop:
            archive = f"default/targets/{target}/included/libtinyasr.a"
            need(m["interop"] == "true" and m["package"] == "io.github.ictimon.tinyasr.internal.capi" and included == {archive},
                 "wrong cinterop payload")
            need(z.getinfo(archive).file_size == record["size"], "wrong embedded archive size")
            with z.open(archive) as f:
                need(hashlib.file_digest(f, "sha256").hexdigest() == record["sha256"], "unattested iOS archive")
        else:
            need("interop" not in m and not included, "unexpected public KLIB native payload")
        return m


def link(a):
    spec = importlib.util.spec_from_file_location("apple_mobile", ROOT/"native-build/apple-mobile.py")
    parser = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(parser)
    receipt = json.loads(RECEIPT.read_text())["files"]
    records = json.loads(ATTEST.read_text())["archives"]
    a.output.mkdir(mode=0o700)
    source = a.output / "Usage.kt"
    shutil.copyfile(Path(__file__).with_name("Usage.kt"), source)
    for suffix, (target, native, platform) in TARGETS.items():
        record = next(r["archive"] for r in records.values() if r["target"] == native)
        module = "tinyasr-kmp-" + suffix
        stem = module + "-" + VERSION
        coordinate = a.repo.joinpath(*GROUP.split("."), module, VERSION)
        main = coordinate / (stem + ".klib")
        interop = coordinate / (stem + "-cinterop-tinyasr.klib")
        m, i = inspect(main,target,False,record),inspect(interop,target,True,record)
        need(i["unique_name"] in m["depends"].split(), "public KLIB missing cinterop dependency")
        dest = a.output / suffix
        dest.mkdir()
        libs = []
        for path in (main,interop):
            copy = dest/path.name
            shutil.copyfile(path,copy);libs.append(copy)
            print("consumer SDK", suffix, copy.name, copy.stat().st_size, digest(copy))
        for artifact, version in (("atomicfu","0.26.1"),("kotlinx-coroutines-core","1.10.2"),
                                  ("kotlinx-serialization-core","1.11.0"),("kotlinx-serialization-json","1.11.0")):
            name = artifact+"-"+suffix
            for file, want in receipt[name+":"+version].items():
                if not file.endswith(".klib"):
                    continue
                path=a.cache / ".m2.cache/org/jetbrains/kotlinx" / name / version / file
                need(path.is_file() and not path.is_symlink() and path.stat().st_size==want["size"]
                     and digest(path)==want["sha256"], "wrong dependency leaf")
                copy=dest/path.name
                shutil.copyfile(path,copy);libs.append(copy)
        argv=[str(a.konanc),"-target",target,"-produce","program","-o",str(dest/"public")]
        for lib in libs: argv += ["-library",str(lib)]
        argv += [str(source)]
        subprocess.run(argv, check=True)
        binary=dest/"public.kexe"
        actual, minimum=parser.object_platform(binary.read_bytes(),2)
        need(actual==platform and minimum==0x000f0000, "wrong consumer Mach-O platform or iOS deployment")
        print("PASS public link ONLY",target,"Mach-O platform",actual,"min iOS15",digest(binary))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("repo","cache","konanc","output"):
        p.add_argument("--"+name,type=Path,required=True)
    a=p.parse_args()
    try:
        link(a)
    except (ValueError,OSError,KeyError,subprocess.CalledProcessError,zipfile.BadZipFile) as failure:
        print("iOS public link failed:",failure,file=sys.stderr);return 1
    return 0

if __name__=="__main__": sys.exit(main())
