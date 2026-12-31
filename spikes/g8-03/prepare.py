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
for tree in ("src@jvm","src@macosArm64","test"):
    shutil.copytree(desktop/tree,a.output/"audio"/tree/"desktop")
# Reproject the same native ingress source into the historical fake
# contract graph (its old default points at the scratch fake binding).
target=a.output/"audio"/"src"/"desktop"
target.mkdir()
ingress=ROOT/"tinyasr-audio"/"src"/"desktop"/"DesktopRingInput.kt"
text=ingress.read_text().replace("package io.github.ictimon.tinyasr.audio","package io.github.ictimon.tinyasr.audio.proposal")
text=text.replace("calls:DesktopCalls):DesktopRingInput", "calls:DesktopCalls=desktopHarnessCalls()):DesktopRingInput")
text=text.replace("}\n\n/**\n * Direct C mono ingress","}\ninternal expect fun desktopHarnessCalls():DesktopCalls\n\n/**\n * Direct C mono ingress",1)
(target/"DesktopFakeInput.kt").write_text(text)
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
