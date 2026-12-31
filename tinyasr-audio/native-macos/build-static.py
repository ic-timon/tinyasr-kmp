#!/usr/bin/env python3
"""Local exact pinned CoreAudio static archive and cinterop definition; no devices."""
import argparse
import ctypes
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from mac_audio_build import ROOT, DESKTOP, call, require, compile_objects

LIBRARY = "libtinyasr-mac-capture.a"
MEMBERS = ["capture_bridge.o", "mac_capture.o", "mac_miniaudio.o", "miniaudio.o"]
SYMBOLS = {"_tc_version", *("_tc_mac_" + name for name in
                            ("prepare", "start", "read", "status", "stop", "abort", "close"))}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def publish_directory(staged, destination):
    if destination.exists():
        require(destination.is_dir() and not destination.is_symlink(), "unsafe existing native output")
        require({p.name for p in destination.iterdir()} == {p.name for p in staged.iterdir()},
                "stale native output; use fresh build directory")
        for source in staged.iterdir():
            other = destination / source.name
            require(other.is_file() and not other.is_symlink() and digest(source) == digest(other),
                    "stale/damaged native output; use fresh build directory")
        return
    require(not destination.is_symlink(), "unsafe native output")
    # Darwin same-parent exclusive rename: never replace another output.
    c = ctypes.CDLL(None, use_errno=True)
    c.renamex_np.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint]
    c.renamex_np.restype = ctypes.c_int
    if c.renamex_np(os.fsencode(staged), os.fsencode(destination), 0x4) != 0:  # RENAME_EXCL
        raise OSError(ctypes.get_errno(), "exclusive native output rename failed")


def build(source, library_dir, definition):
    library_dir, definition = library_dir.absolute(), definition.absolute()
    library_dir.parent.mkdir(parents=True, exist_ok=True)
    definition.parent.mkdir(parents=True, exist_ok=True)
    directory = str(library_dir)
    require(not any(c in directory for c in ('"', '\n', '\r', '\\')), "invalid cinterop output path")
    with tempfile.TemporaryDirectory(prefix="tinyasr-native-audio-", dir=library_dir.parent) as td:
        work = Path(td)
        _, objects = compile_objects(work, source)
        staged = work / "library"
        staged.mkdir()
        archive = staged / LIBRARY
        # Apple ar otherwise writes wall-clock member and TOC dates, even
        # when every object is byte-identical across checkout roots.
        subprocess.run(["xcrun", "ar", "rcs", str(archive), *map(str, objects)],
                       env={**os.environ, "ZERO_AR_DATE": "1"}, check=True)
        require(call("xcrun", "ar", "-t", archive, capture=True).splitlines() == ["__.SYMDEF SORTED", *MEMBERS], "wrong archive membership")
        require(call("xcrun", "lipo", "-archs", archive, capture=True).strip() == "arm64", "wrong architecture")
        exports = {line.split()[-1] for line in call("xcrun", "nm", "-gU", archive, capture=True).splitlines()
                   if len(line.split()) >= 3}
        require(SYMBOLS <= exports and not any(s.startswith("_Java_") for s in exports), "wrong C ABI / JNI symbol")
        for name in ("capture_bridge.h", "mac_capture.h"):
            shutil.copyfile(DESKTOP / "c" / name, staged / name)
        receipt = {"schema": 1, "target": "macos_arm64", "abi": 1, "archive": LIBRARY,
                   "sha256": digest(archive), "size": archive.stat().st_size,
                   "miniaudio_lock_sha256": digest(DESKTOP / "miniaudio-candidate.lock.json"),
                   "members": MEMBERS, "required_symbols": sorted(SYMBOLS)}
        (staged / "receipt.json").write_text(json.dumps(receipt, sort_keys=True, indent=2) + "\n")
        publish_directory(staged, library_dir)
        data = ("headers = capture_bridge.h mac_capture.h\n"
                "headerFilter = capture_bridge.h mac_capture.h\n"
                "excludedFunctions = tc_create_fake tc_fake_push tc_start tc_status tc_read tc_seal tc_abort tc_close\n"
                "package = io.github.ictimon.tinyasr.audio.capi\n"
                f'compilerOpts = -I"{directory}"\n'
                f'staticLibraries = {LIBRARY}\n'
                f'libraryPaths = "{directory}"\n'
                "linkerOpts = -framework CoreFoundation -framework CoreAudio -framework AudioToolbox\n").encode()
        require(not definition.is_symlink(), "unsafe cinterop definition")
        if definition.exists():
            require(definition.is_file() and definition.read_bytes() == data, "stale cinterop definition")
        else:
            fd, name = tempfile.mkstemp(prefix="audio-def-", dir=definition.parent)
            try:
                with os.fdopen(fd, "wb") as stream:
                    stream.write(data)
                os.link(name, definition)
            finally:
                os.unlink(name)
        print("Verified native audio archive:", json.dumps(receipt, sort_keys=True))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--library-dir", type=Path, required=True)
    parser.add_argument("--definition", type=Path, required=True)
    a = parser.parse_args()
    try:
        build(a.source, a.library_dir, a.definition)
    except (ValueError, OSError, subprocess.CalledProcessError) as failure:
        print("Native audio build failed:", failure, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
