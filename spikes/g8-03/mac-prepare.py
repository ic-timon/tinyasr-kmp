#!/usr/bin/env python3
"""Isolated real Mac compile/link projection; never launches capture."""
import argparse
from pathlib import Path
import shutil
import subprocess
import sys

ROOT=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("upstream",type=Path)
a=p.parse_args()
desktop=ROOT/"tinyasr-audio/desktop"
subprocess.run([sys.executable,str(desktop/"verify-miniaudio.py"),str(a.upstream)],check=True)
subprocess.run([sys.executable,str(ROOT/"spikes/g8-03/prepare.py"),str(a.output)],check=True)
for tree in ("src","src@jvm","src@macosArm64","test","test@jvm"):
    shutil.copytree(desktop/"mac"/tree,a.output/"audio"/tree/"mac")
native=a.output/"native-fake"
for name in ("mac_capture.c","mac_capture.h","mac_driver.h","mac_miniaudio.c","mac_no_device_writes.h"):
    shutil.copy2(desktop/"c"/name,native/name)
for name in ("verify-miniaudio.py","miniaudio-candidate.lock.json"):
    shutil.copy2(desktop/name,native/name)
(native/"upstream").mkdir()
for name in ("miniaudio.c","miniaudio.h","LICENSE","README.md","CHANGES.md"):
    shutil.copy2(a.upstream/name,native/"upstream"/name)
shutil.copy2(ROOT/"spikes/g8-03/MacActions.kt",a.output/"capture-build/src/Actions.kt")
