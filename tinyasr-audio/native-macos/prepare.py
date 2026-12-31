#!/usr/bin/env python3
"""Opt-in actual Native audio producer; ordinary root builds stay source-free."""
import argparse
import shutil
import subprocess
import sys
from pathlib import Path

NATIVE = Path(__file__).resolve().parent
AUDIO = NATIVE.parent
ROOT = AUDIO.parent

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--miniaudio", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    a = parser.parse_args()
    verifier = AUDIO / "desktop/verify-miniaudio.py"
    subprocess.run([sys.executable, str(verifier), str(a.miniaudio)], check=True)
    a.output.mkdir(mode=0o700)  # new scratch only, never overwrite
    audio = a.output / "audio"
    audio.mkdir()
    for name in ("src", "src@macosArm64", "test"):
        shutil.copytree(AUDIO / name, audio / name)
    shutil.copytree(AUDIO / "src@desktopMac", audio / "src", dirs_exist_ok=True)
    # Actual hardware target is opt-in. The default Native declaration is
    # explicitly unsupported, not an implementation used in this package.
    (audio / "src@macosArm64/MacCaptureUnavailable.kt").unlink()
    shutil.copyfile(NATIVE / "MacMicrophoneHardware.kt", audio / "src@macosArm64/MacMicrophoneHardware.kt")
    (audio / "module.yaml").write_text("""product:
  type: kmp/lib
  platforms: [macosArm64]
repositories:
  - url: mavenLocal
dependencies:
  - org.tinyasr.g2check:tinyasr-kmp-macosarm64:0.0.1-g2-07-native: exported
  - org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2: exported
test-dependencies:
  - org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2
plugins:
  audio-build: enabled
settings:
  kotlin:
    version: 2.5.0
""")
    native = audio / "native-input"
    upstream = native / "upstream"
    c = native / "desktop/c"
    c.mkdir(parents=True)
    upstream.mkdir()
    for name in ("capture_bridge.c", "capture_bridge.h", "capture_internal.h", "mac_capture.c",
                 "mac_capture.h", "mac_driver.h", "mac_miniaudio.c", "mac_no_device_writes.h"):
        shutil.copyfile(AUDIO / "desktop/c" / name, c / name)
    for name in ("verify-miniaudio.py", "miniaudio-candidate.lock.json"):
        shutil.copyfile(AUDIO / "desktop" / name, native / "desktop" / name)
    for name in ("miniaudio.c", "miniaudio.h", "LICENSE", "README.md", "CHANGES.md"):
        shutil.copyfile(a.miniaudio / name, upstream / name)
    subprocess.run([sys.executable, str(native / "desktop/verify-miniaudio.py"), str(upstream)], check=True)
    shutil.copyfile(AUDIO / "mac_audio_build.py", native / "mac_audio_build.py")
    shutil.copyfile(NATIVE / "build-static.py", native / "build-static.py")
    shutil.copytree(NATIVE / "plugin", a.output / "audio-build")
    shutil.copy2(ROOT / "kotlin", a.output / "kotlin")
    (a.output / "project.yaml").write_text("modules:\n  - audio\n  - audio-build\nplugins:\n  - ./audio-build\n")
    print("Prepared actual Native audio producer against staged core coordinate; no capture, no download")

if __name__ == "__main__":
    main()
