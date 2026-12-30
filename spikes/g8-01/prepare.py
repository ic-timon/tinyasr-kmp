#!/usr/bin/env python3
"""Build a scratch proposal graph with the exact accepted G1-02 core."""
import argparse
import shutil
from pathlib import Path

root=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("--core-only",action="store_true")
p.add_argument("--data-plane",action="store_true",help="include staged common G8-02 production data plane")
p.add_argument("--all-targets",action="store_true",help="compile-only projection for current four configured targets")
args=p.parse_args()
if args.core_only and args.data_plane:
    p.error("core-only excludes the optional audio data plane")
args.output.mkdir()
for name in (("core-only",) if args.core_only else ("audio","consumer")):
    shutil.copytree(root/"spikes/g8-01"/name,args.output/name)
shutil.copytree(root/"spikes/g1-02/contract",args.output/"core-contract")
if args.core_only:
    (args.output/"project.yaml").write_text("modules:\n  - core-contract\n  - core-only\n")
else:
    shutil.copy2(root/"spikes/g8-01/project.yaml",args.output/"project.yaml")
if args.data_plane:
    shutil.copytree(root/"tinyasr-audio/src", args.output/"audio/src/data")
    shutil.copytree(root/"tinyasr-audio/test", args.output/"audio/test/data")
    shutil.copytree(root/"tinyasr-audio/test@jvm", args.output/"audio/test@jvm")
if args.all_targets:
    # Projection only: no actual device port or browser runtime.
    names=("core-contract","core-only") if args.core_only else ("core-contract","audio","consumer")
    for name in names:
        module=args.output/name/"module.yaml"
        text=module.read_text()
        text=text.replace("platforms: [jvm, macosArm64]", "platforms: [jvm, android, macosArm64, wasmJs]")
        text += "  android:\n    namespace: io.github.ictimon.tinyasr.g8." + name.replace("-", "") + "\n    minSdk: 23\n    compileSdk: 36\n    targetSdk: 36\n    buildToolsVersion: \"36.0.0\"\n"
        module.write_text(text)
for name in ("kotlin","kotlin.bat"):
    shutil.copy2(root/name,args.output/name)
