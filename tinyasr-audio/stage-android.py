#!/usr/bin/env python3
"""Stage fresh local Android-only audio/core AAR locators, not KMP publication."""
import argparse
import importlib.util
import hashlib
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GROUP = "org.tinyasr.g8check"
VERSION = "0.0.1-g8-android"
CORE = "tinyasr-kmp-android-local"
AUDIO = "tinyasr-audio-android-local"
NS = "{http://schemas.android.com/apk/res/android}"
sys.path.insert(0, str(ROOT / "native-build"))
spec = importlib.util.spec_from_file_location("android_stage", ROOT / "native-build/android-package.py")
adapter = importlib.util.module_from_spec(spec)
spec.loader.exec_module(adapter)


def pom(module, dependencies):
    text = ('<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
            f"<groupId>{GROUP}</groupId><artifactId>{module}</artifactId><version>{VERSION}</version>"
            '<packaging>aar</packaging><licenses><license><name>Apache License, Version 2.0</name>'
            '<url>https://www.apache.org/licenses/LICENSE-2.0</url></license></licenses><dependencies>')
    for group, artifact, version, scope in dependencies:
        text += (f"<dependency><groupId>{group}</groupId><artifactId>{artifact}</artifactId>"
                 f"<version>{version}</version><scope>{scope}</scope></dependency>")
    return text + "</dependencies></project>\n"


def stage(build, output):
    need = adapter.require
    need(not output.exists() and not output.is_symlink() and output.parent.is_dir(), "new scratch repository required")
    core = build / "tasks/_tinyasr-kmp_aarAndroidDebug/tinyasr-kmp-jvm.aar"
    audio = build / "tasks/_tinyasr-audio_aarAndroidDebug/tinyasr-audio-jvm.aar"
    data = adapter.regular(audio)
    files = adapter.read_zip(data)
    need(set(files) == {"AndroidManifest.xml", "libs/tinyasr-audio-jvm.jar"}, "unexpected audio AAR entries")
    manifest = ET.fromstring(files["AndroidManifest.xml"])
    need(manifest.tag == "manifest" and manifest.get("package") == "io.github.ictimon.tinyasr.audio"
         and len(list(manifest)) == 1 and manifest[0].tag == "uses-sdk"
         and manifest[0].get(NS + "minSdkVersion") == "23", "audio AAR must be permission/component-free, minSdk23")
    classes = adapter.read_zip(files["libs/tinyasr-audio-jvm.jar"])
    need({"io/github/ictimon/tinyasr/audio/AndroidMicrophoneAccess.class", "io/github/ictimon/tinyasr/audio/AndroidMicrophoneAccessKt.class",
          "io/github/ictimon/tinyasr/audio/AndroidCaptureBackend.class"}.issubset(classes), "wrong audio classes")
    need(not any(name.endswith((".so", ".dylib", ".dll", ".a")) or "MacMicrophoneAccess" in name
                 or "AndroidCaptureBackendTest" in name for name in classes), "unexpected platform/test payload")
    with tempfile.TemporaryDirectory(prefix="local-android-audio-", dir=output.parent) as td:
        work = Path(td)
        packed = work / "core.aar"
        subprocess.run([sys.executable, str(ROOT / "native-build/android-package.py"), "aar",
                        "--build-dir", str(build), "--input", str(core), "--output", str(packed)], check=True)
        core_classes = adapter.read_zip(adapter.read_zip(packed.read_bytes())["libs/tinyasr-kmp-jvm.jar"])
        need("io/github/ictimon/tinyasr/OwnedAudioInput.class" in core_classes, "core AAR predates owned-input API")
        tree = work / "repo"
        core_deps = (("org.jetbrains.kotlinx", "kotlinx-serialization-json-jvm", "1.11.0", "runtime"),
                     ("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.10.2", "compile"),
                     *(("org.jetbrains.kotlin", name, "2.5.0", "runtime")
                       for name in ("kotlin-stdlib", "kotlin-stdlib-jdk7", "kotlin-stdlib-jdk8")))
        audio_deps = ((GROUP, CORE, VERSION, "compile"),
                      ("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.10.2", "compile"))
        paths = []
        for module, payload, deps in ((CORE, packed.read_bytes(), core_deps), (AUDIO, data, audio_deps)):
            coord = tree.joinpath(*GROUP.split("."), module, VERSION)
            coord.mkdir(parents=True)
            aar = coord / f"{module}-{VERSION}.aar"
            aar.write_bytes(payload)
            meta = aar.with_suffix(".pom")
            meta.write_text(pom(module, deps))
            paths.extend((aar, meta))
            print(f"{module} SHA256={hashlib.sha256(payload).hexdigest()} size={len(payload)}")
        (tree/"SHA256SUMS").write_text("".join(f"{adapter.b.digest(p)}  {p.relative_to(tree).as_posix()}\n" for p in paths))
        adapter.b.rename_exclusive(tree, output)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--build-dir", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    a = p.parse_args()
    try:
        stage(a.build_dir.absolute(), a.output.absolute())
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as failure:
        print("Android audio stage failed:", failure, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
