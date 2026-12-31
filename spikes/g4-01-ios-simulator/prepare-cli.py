#!/usr/bin/env python3
"""Link standalone source-free iOS-simulator smoke without UIKit."""
import argparse
import hashlib
import importlib.util
import json
import subprocess
import sys
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("app-build","output","konanc"):p.add_argument("--"+name,type=Path,required=True)
    a=p.parse_args()
    spec=importlib.util.spec_from_file_location("apple_packs",ROOT/"model-packs/apple/packs.py")
    packs=importlib.util.module_from_spec(spec);spec.loader.exec_module(packs)
    packs.outside_checkout(a.output)
    if not a.output.resolve().is_relative_to(Path("/tmp").resolve()):
        raise ValueError("private scratch output required")
    receipt=json.loads((a.app_build/"app-receipt.json").read_text())
    libs=[]
    for filename,want in receipt["dependencies"].items():
        path=a.app_build/"libraries"/filename
        if path.is_symlink() or packs.digest(path)!=want:raise ValueError("staged SDK dependency differs")
        libs.append(path)
    a.output.mkdir(mode=0o700)
    binary=a.output/"sdk-probe"
    subprocess.run(packs.compiler_command(a.konanc,"ios_simulator_arm64",binary,libs,
        [Path(__file__).with_name("CliUsage.kt"),ROOT/"spikes/g3-04-auto/platforms/NativePcm.kt"]),check=True)
    exe=binary.with_suffix(".kexe")
    parser=packs.load_module("apple_mobile",ROOT/"native-build/apple-mobile.py")
    platform,minimum=parser.object_platform(exe.read_bytes(),2)
    if platform!=7 or minimum!=0x000f0000:raise ValueError("not iOS ARM64 simulator")
    subprocess.run(["/usr/bin/codesign","--force","--sign","-","--timestamp=none",str(exe)],check=True)
    subprocess.run(["/usr/bin/codesign","--verify","--strict",str(exe)],check=True)
    (a.output/"cli-receipt.json").write_text(json.dumps({"platform":platform,"minimum":minimum,
        "executable":packs.digest(exe),"dependencies":receipt["dependencies"]},sort_keys=True,indent=2)+"\n")
    print("source-free simulator CLI link",packs.digest(exe))


if __name__=="__main__":main()
