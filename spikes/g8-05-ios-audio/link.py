#!/usr/bin/env python3
"""Source-free ordinary iOS optional audio public compile/link only."""
import argparse
import importlib.util
import json
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True

def link(a):
    spec=importlib.util.spec_from_file_location("apple_pack",ROOT/"model-packs/apple/packs.py")
    packs=importlib.util.module_from_spec(spec);spec.loader.exec_module(packs)
    packs.outside_checkout(a.output)
    if not a.output.resolve().is_relative_to(Path("/tmp").resolve()):raise ValueError("private scratch required")
    a.output.mkdir(mode=0o700)
    parser=packs.load_module("apple_mobile",ROOT/"native-build/apple-mobile.py")
    receipt={}
    for target in ("iosArm64","iosSimulatorArm64"):
        native,_,platform,_=packs.TARGETS[target]
        dest=a.output/target;dest.mkdir()
        libs=dest/"libraries";libs.mkdir()
        dependencies=packs.copy_dependencies(a.build,a.cache,target,libs)
        audio=a.build/"tasks"/("_tinyasr-audio_compile"+target[0].upper()+target[1:]+"Debug")/"tinyasr-audio.klib"
        if audio.is_symlink() or not audio.is_file():raise ValueError("ordinary audio KLIB required")
        with zipfile.ZipFile(audio) as archive:
            names=archive.namelist()
            if len(names)!=len(set(names)) or any("/included/" in n and not n.endswith("/") for n in names):
                raise ValueError("unexpected optional audio embedded native payload")
            manifest=dict(line.split("=",1) for line in archive.read("default/manifest").decode().splitlines())
            if manifest["native_targets"]!=native or manifest["compiler_version"]!="2.5.0" or manifest["unique_name"]!="tinyasr-audio":
                raise ValueError("wrong audio KLIB target")
            if "tinyasr-kmp" not in manifest["depends"].split() or "org.jetbrains.kotlin.native.platform.AVFAudio" not in manifest["depends"].split():
                raise ValueError("wrong audio/core/AVFAudio dependency")
        copy=libs/audio.name;shutil.copyfile(audio,copy);dependencies.append(copy)
        binary=dest/"public"
        subprocess.run(packs.compiler_command(a.konanc,native,binary,dependencies,[Path(__file__).with_name("Usage.kt")]),check=True)
        exe=binary.with_suffix(".kexe")
        actual,minimum=parser.object_platform(exe.read_bytes(),2)
        if actual!=platform or minimum!=0x000f0000:raise ValueError("wrong linked Apple target/deployment")
        receipt[target]={"audio":packs.digest(copy),"consumer":packs.digest(exe),"platform":actual,"minimum":minimum,
                          "core":packs.digest(libs/"tinyasr-kmp.klib")}
        print("PASS link ONLY",target,receipt[target])
    (a.output/"receipt.json").write_text(json.dumps(receipt,indent=2,sort_keys=True)+"\n")

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for option in ("build","cache","konanc","output"):p.add_argument("--"+option,type=Path,required=True)
    link(p.parse_args())
