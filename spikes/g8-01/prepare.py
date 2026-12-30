#!/usr/bin/env python3
"""Build a scratch proposal graph with the exact accepted G1-02 core."""
import argparse
import shutil
from pathlib import Path

root=Path(__file__).resolve().parents[2]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("--core-only",action="store_true")
args=p.parse_args()
args.output.mkdir()
for name in (("core-only",) if args.core_only else ("audio","consumer")):
    shutil.copytree(root/"spikes/g8-01"/name,args.output/name)
shutil.copytree(root/"spikes/g1-02/contract",args.output/"core-contract")
if args.core_only:
    (args.output/"project.yaml").write_text("modules:\n  - core-contract\n  - core-only\n")
else:
    shutil.copy2(root/"spikes/g8-01/project.yaml",args.output/"project.yaml")
for name in ("kotlin","kotlin.bat"):
    shutil.copy2(root/name,args.output/name)
