"""Exact CoreAudio-only pinned C object compilation shared by local packages."""
import platform
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DESKTOP = ROOT / "desktop"
FLAGS = [
    "-DMA_ENABLE_ONLY_SPECIFIC_BACKENDS", "-DMA_ENABLE_COREAUDIO", "-DMA_NO_NULL",
    "-DMA_NO_DECODING", "-DMA_NO_ENCODING", "-DMA_NO_ENGINE", "-DMA_NO_RESOURCE_MANAGER",
    "-DMA_NO_NODE_GRAPH", "-DMA_NO_GENERATION", "-DMA_NO_RUNTIME_LINKING",
]
FRAMEWORKS = ["-framework", "CoreFoundation", "-framework", "CoreAudio", "-framework", "AudioToolbox"]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def call(*args, capture=False):
    return subprocess.run([str(a) for a in args], check=True, text=True,
                          stdout=subprocess.PIPE if capture else None,
                          stderr=None).stdout


def verify_source(source):
    call(sys.executable, DESKTOP / "verify-miniaudio.py", source)


def compile_objects(work, source):
    require(platform.system() == "Darwin" and platform.machine() == "arm64",
            "macOS ARM64 only")
    require(call("xcodebuild", "-version", capture=True).strip() == "Xcode 27.2\nBuild version 27B52",
            "exact Xcode pin required")
    verify_source(source)
    inputs = work / "miniaudio"
    inputs.mkdir()
    for name in ("miniaudio.c", "miniaudio.h", "LICENSE", "README.md", "CHANGES.md"):
        shutil.copyfile(source / name, inputs / name)
    verify_source(inputs)
    c = DESKTOP / "c"
    cc = ["xcrun", "clang", "-arch", "arm64", "-std=c11", "-O2", "-fvisibility=hidden",
          "-Wall", "-Wextra", "-Werror", "-I" + str(c),
          "-fmacro-prefix-map=" + str(work) + "=/tinyasr-audio/build",
          "-fmacro-prefix-map=" + str(ROOT) + "=/tinyasr-audio/source"]
    objects = []
    for name in ("capture_bridge", "mac_capture", "mac_miniaudio", "miniaudio"):
        obj = work / (name + ".o")
        path = inputs / "miniaudio.c" if name == "miniaudio" else c / (name + ".c")
        flags = [*FLAGS, "-I" + str(inputs)] if name in {"mac_miniaudio", "miniaudio"} else []
        if name == "miniaudio":
            call(*[arg for arg in cc if arg not in {"-Wall", "-Wextra", "-Werror"}], *flags, "-c", path, "-o", obj)
        else:
            call(*cc, *flags, "-c", path, "-o", obj)
        objects.append(obj)
    return cc, objects
