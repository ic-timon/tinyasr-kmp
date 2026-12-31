#!/usr/bin/env python3
"""Link a local UIKit smoke app from verified staged iOS simulator leaf KLIBs."""
import argparse
import hashlib
import importlib.util
import json
import plistlib
import shutil
import subprocess
import sys
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
BUNDLE="io.github.ictimon.tinyasr.sdk-sim-probe"
TARGET="iosSimulatorArm64"
NATIVE="ios_simulator_arm64"
PCM_SHA="06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f"


def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path)
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    return module


def prepare(a):
    packs=load("apple_packs",ROOT/"model-packs/apple/packs.py")
    packs.outside_checkout(a.output)
    if not a.output.resolve().is_relative_to(Path("/tmp").resolve()):
        raise ValueError("private scratch output required")
    if a.pcm.is_symlink() or not a.pcm.is_file() or a.pcm.stat().st_size!=482560 or packs.digest(a.pcm)["sha256"]!=PCM_SHA:
        raise ValueError("pinned English PCM differs")
    a.output.mkdir(mode=0o700)
    record=json.loads((a.stage/"pack-receipt.json").read_text())["targets"][TARGET]
    libs=a.output/"libraries";libs.mkdir()
    dependencies=[]
    for filename,want in record["dependencies"].items():
        path=a.stage/TARGET/"dependencies"/filename
        if path.is_symlink() or packs.digest(path)!=want:
            raise ValueError("staged SDK dependency digest differs")
        dest=libs/filename;shutil.copyfile(path,dest);dependencies.append(dest)
    names=("common","latin")
    for name in names:
        path=a.stage/TARGET/"packs"/f"tinyasr-model-{name}.klib"
        if packs.inspect_pack(path,NATIVE,name)!=record["packs"][name]:
            raise ValueError("descriptor KLIB digest differs")
        dest=libs/path.name;shutil.copyfile(path,dest);dependencies.append(dest)
    app=a.output/"TinyAsrSDKProbe.app";app.mkdir()
    info={"CFBundleIdentifier":BUNDLE,"CFBundleName":"TinyASR SDK Probe",
          "CFBundleDisplayName":"TinyASR SDK Probe","CFBundleExecutable":"TinyAsrSDKProbe.kexe",
          "CFBundlePackageType":"APPL","CFBundleVersion":"1","CFBundleShortVersionString":"1.0",
          "CFBundleSupportedPlatforms":["iPhoneSimulator"],"MinimumOSVersion":"15.0",
          "LSRequiresIPhoneOS":True,"UIDeviceFamily":[1,2],"UILaunchScreen":{}}
    (app/"Info.plist").write_bytes(plistlib.dumps(info))
    shutil.copyfile(a.pcm,app/"en.f32le")
    packs.selected_resources(a.stage,names,app,False)
    source=Path(__file__).with_name("Usage.kt")
    helper=ROOT/"spikes/g3-04-auto/platforms/NativePcm.kt"
    linked=a.output/"linked";linked.mkdir()
    subprocess.run(packs.compiler_command(a.konanc,NATIVE,linked/"TinyAsrSDKProbe",
                   dependencies,[source,helper]),check=True)
    exe=app/"TinyAsrSDKProbe.kexe"
    shutil.copy2(linked/exe.name,exe)
    parser=packs.load_module("apple_mobile",ROOT/"native-build/apple-mobile.py")
    platform,minimum=parser.object_platform(exe.read_bytes(),2)
    if platform!=7 or minimum!=0x000f0000:
        raise ValueError("not the verified ARM64 simulator Mach-O deployment")
    # Ad-hoc local Simulator application only, no identity, provisioning or
    # developer distribution signing. No entitlements or permission keys.
    subprocess.run(["/usr/bin/codesign","--force","--sign","-","--timestamp=none",str(app)],check=True)
    subprocess.run(["/usr/bin/codesign","--verify","--strict",str(app)],check=True)
    if packs.digest(app/"en.f32le")["sha256"]!=PCM_SHA:
        raise ValueError("copied PCM differs")
    report={"bundle":BUNDLE,"executable":packs.digest(exe),"platform":platform,
            "minimum":minimum,"pcm":packs.digest(app/"en.f32le"),
            "dependencies":{p.name:packs.digest(p) for p in dependencies},
            "models":{f:packs.digest(app/"TinyASRModels"/(name+".bundle")/f)
                      for name in names for f in packs.PINS[name][2]}}
    (a.output/"app-receipt.json").write_text(json.dumps(report,sort_keys=True,indent=2)+"\n")
    print("verified simulator link and local ad-hoc signature:",report["executable"])


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for option in ("stage","konanc","pcm","output"):
        p.add_argument("--"+option,type=Path,required=True)
    prepare(p.parse_args())
