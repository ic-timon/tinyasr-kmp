#!/usr/bin/env python3
"""Isolated macOS ARM64 desktop synthetic JNI/cinterop graph; no miniaudio linkage."""
import argparse
import shutil
import subprocess
import sys
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
a=p.parse_args()
subprocess.run([sys.executable,str(ROOT/"spikes/g8-01/prepare.py"),"--data-plane",str(a.output)],check=True)
desktop=ROOT/"tinyasr-audio/desktop"
for tree in ("src","src@jvm","src@macosArm64","test"):
    shutil.copytree(desktop/tree,a.output/"audio"/tree/"desktop")
native=a.output/"native-fake"
native.mkdir()
for name in ("capture_bridge.c","capture_bridge.h","capture_internal.h"):
    shutil.copy2(desktop/"c"/name,native/name)
shutil.copytree(ROOT/"spikes/g8-03/plugin",a.output/"capture-build")
project=a.output/"project.yaml"
project.write_text(project.read_text().replace("modules:\n","modules:\n  - capture-build\n",1)+
                   "\nplugins:\n  - ./capture-build\n")
module=a.output/"audio/module.yaml"
text=module.read_text()
module.write_text(text.replace("settings:\n","plugins:\n  capture-build: enabled\nsettings:\n",1))
