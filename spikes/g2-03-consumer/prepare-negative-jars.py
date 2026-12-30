#!/usr/bin/env python3
"""Create only disposable JVM resource corruption/lookup controls; no models."""
import argparse
import hashlib
import warnings
from pathlib import Path
from zipfile import ZipFile

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("artifact", type=Path)
p.add_argument("output", type=Path)
args = p.parse_args()
args.output.mkdir()
base = "tinyasr/runtime/macos-arm64/"
manifest, library = base + "manifest.txt", base + "libtinyasr-jni.dylib"

with ZipFile(args.artifact) as jar:
    assert len(jar.namelist()) == len(set(jar.namelist()))
    content = {i.filename: jar.read(i) for i in jar.infolist()}
assert manifest in content and library in content
m, lib = content[manifest], content[library]
assert len(lib) > 32

def emit(name, replacements, extra=None):
    with ZipFile(args.output / (name + ".jar"), "x") as jar:
        for key, data in content.items():
            data = replacements.get(key, data)
            if data is not None:
                jar.writestr(key, data)
        if extra:
            with warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                jar.writestr(*extra)

emit("missing", {manifest: None})
emit("manifest", {manifest: m.replace(b"abi=10", b"abi=11")})
emit("digest", {library: lib[:-1] + bytes([lib[-1] ^ 1])})
wrong_arch = lib[:4] + b"\x07\x00\x00\x01" + lib[8:]
emit("arch", {library: wrong_arch, manifest: m.replace(hashlib.sha256(lib).hexdigest().encode(), hashlib.sha256(wrong_arch).hexdigest().encode())})
emit("duplicate", {}, extra=(manifest, m))
with ZipFile(args.output / "shadow.jar", "x") as jar:
    jar.writestr(manifest, b"bad shadow data")
print("Prepared five negative copies and one resource-only shadow JAR")
