#!/usr/bin/env python3
"""Opt-in local audio JAR packaging; no device, permissions, download or publish."""
import argparse
import hashlib
import os
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

from mac_audio_build import ROOT, DESKTOP, FRAMEWORKS, call, require, compile_objects

PREFIX = "tinyasr/audio/runtime/macos-arm64/"
LIBRARY = "libtinyasr-mac-capture.dylib"
METHODS = ("version", "prepare", "start", "read", "status", "seal", "abort", "close")
JNI = "_Java_io_github_ictimon_tinyasr_audio_MacJniBindings_"


def link(work, source):
    jdk = Path(os.environ["JAVA_HOME"])
    require("21.0.12" in subprocess.check_output([jdk / "bin/java", "-version"],
             stderr=subprocess.STDOUT, text=True), "pinned JDK21 required")
    cc, objects = compile_objects(work, source)
    library = work / LIBRARY
    aliases = ["-DJava_io_github_ictimon_tinyasr_audio_proposal_MacJni_" + method + "=Java_io_github_ictimon_tinyasr_audio_MacJniBindings_" + method
               for method in METHODS]
    call(*cc, "-dynamiclib", "-I" + str(jdk / "include"), "-I" + str(jdk / "include/darwin"),
         *aliases, DESKTOP / "jni/mac_capture_jni.c", *objects, *FRAMEWORKS,
         "-Wl,-install_name,@rpath/" + LIBRARY, "-Wl,-dead_strip",
         *["-Wl,-exported_symbol," + JNI + method for method in METHODS], "-o", library)
    require(call("xcrun", "lipo", "-archs", library, capture=True).strip() == "arm64", "wrong architecture")
    exports = {line.split()[-1] for line in call("xcrun", "nm", "-gU", library, capture=True).splitlines() if line.strip()}
    require(exports == {JNI + method for method in METHODS}, "unexpected exported symbols")
    require(call("xcrun", "otool", "-D", library, capture=True).splitlines()[1:] == ["@rpath/" + LIBRARY],
            "wrong install name")
    dependencies = [line.strip().split(" (compatibility version", 1)[0]
                    for line in call("xcrun", "otool", "-L", library, capture=True).splitlines()[1:]]
    expected = {"@rpath/" + LIBRARY, "/usr/lib/libSystem.B.dylib",
                "/System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation",
                "/System/Library/Frameworks/CoreAudio.framework/Versions/A/CoreAudio",
                "/System/Library/Frameworks/AudioToolbox.framework/Versions/A/AudioToolbox"}
    require(set(dependencies) == expected and len(dependencies) == len(expected), "unexpected dylib dependencies")
    call("/usr/bin/codesign", "--verify", "--strict", library)
    data = library.read_bytes()
    require(32 <= len(data) <= 32 * 1024 * 1024, "invalid library length")
    return data


def stage(jar, miniaudio, output):
    jar, output = jar.absolute(), output.absolute()
    require(jar.is_file() and not jar.is_symlink() and 0 < jar.stat().st_size <= 32 * 1024 * 1024,
            "ordinary audio producer JAR required")
    require(not output.exists() and not output.is_symlink() and output.parent.is_dir()
            and not output.parent.is_symlink(), "new output within existing scratch directory required")
    with zipfile.ZipFile(jar) as original:
        entries = original.infolist()
        names = [entry.filename for entry in entries]
        require(len(names) == len(set(names)) and len(names) <= 2000 and
                sum(entry.file_size for entry in entries) <= 32 * 1024 * 1024, "invalid base JAR")
        require({"io/github/ictimon/tinyasr/audio/MacJniBindings.class", "io/github/ictimon/tinyasr/audio/AudioJvmRuntime.class",
                 "io/github/ictimon/tinyasr/audio/MacMicrophoneKt.class"}.issubset(names), "wrong audio producer JAR")
        require(not any(name.startswith("tinyasr/audio/runtime/") or
                        (name.upper().startswith("META-INF/") and name.upper().endswith((".SF", ".RSA", ".DSA", ".EC")))
                        or name.startswith("/") or "\\" in name or ".." in name.split("/")
                        for name in names), "already packaged, signed or unsafe JAR")
        with tempfile.TemporaryDirectory(prefix="tinyasr-audio-stage-", dir=output.parent) as td:
            work = Path(td)
            data = link(work, miniaudio)
            digest = hashlib.sha256(data).hexdigest()
            manifest = f"format=1\nplatform=macos-arm64\nabi=1\nsize={len(data)}\nsha256={digest}\n"
            target = work / "audio.jar"
            with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_DEFLATED) as result:
                for entry in entries:
                    result.writestr(entry, original.read(entry))
                for name, content in ((PREFIX + LIBRARY, data), (PREFIX + "manifest.txt", manifest.encode("ascii")),
                                      ("META-INF/tinyasr-audio-LICENSE.txt", (ROOT.parent / "LICENSE").read_bytes()),
                                      ("META-INF/tinyasr-audio-miniaudio-LICENSE.txt", (work / "miniaudio/LICENSE").read_bytes()),
                                      ("META-INF/tinyasr-audio-NOTICE.txt", b"miniaudio 0.11.26, MIT-0; standalone LICENSE Copyright 2025 David Reid; header MIT-0 Copyright 2026 David Reid.\n")):
                    require(name not in names, "duplicate native/license entry")
                    info = zipfile.ZipInfo(name)
                    info.compress_type = zipfile.ZIP_DEFLATED
                    result.writestr(info, content)
            with zipfile.ZipFile(target) as result:
                require(result.testzip() is None and result.read(PREFIX + LIBRARY) == data, "bad staged artifact")
            os.link(target, output)  # exclusive same-filesystem publication
            print(f"Local optional audio JAR SHA256={hashlib.sha256(target.read_bytes()).hexdigest()} bytes={target.stat().st_size}")
            print(f"Mac audio dylib SHA256={digest} bytes={len(data)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", required=True, type=Path)
    parser.add_argument("--miniaudio", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    arguments = parser.parse_args()
    try:
        stage(arguments.jar, arguments.miniaudio, arguments.output)
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError, zipfile.BadZipFile) as failure:
        print("Audio package failed:", failure, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
