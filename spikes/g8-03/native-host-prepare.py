#!/usr/bin/env python3
"""Dedicated isolated Native application projection, never launch GUI."""
import argparse, shutil, subprocess, sys
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("upstream",type=Path)
a=p.parse_args()
subprocess.run([sys.executable,str(ROOT/"spikes/g8-03/mac-prepare.py"),str(a.output),str(a.upstream)],check=True)
audio=a.output/"audio"
app=a.output/"native-app";app.mkdir()
for name in ("src","src@macosArm64"):
    shutil.copytree(audio/name,app/name)
shutil.copyfile(ROOT/"tinyasr-audio/desktop/mac/native-host/Main.kt",app/"src@macosArm64/Main.kt")
(app/"module.yaml").write_text("""product: macos/app
dependencies:
  - ../core-contract
  - org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2
plugins:
  capture-build: enabled
settings:
  kotlin:
    version: 2.5.0
""")
(a.output/"project.yaml").write_text("""modules:
  - capture-build
  - core-contract
  - native-app
plugins:
  - ./capture-build
""")
shutil.copytree(ROOT/"tinyasr-audio/desktop/host",a.output/"native-fake/host")
shutil.copyfile(ROOT/"spikes/g8-03/NativeHostActions.kt",a.output/"capture-build/src/Actions.kt")
