#!/usr/bin/env python3
"""Prepare or verify the private Android SDK fixture APK; no adb/device."""
import argparse
import re
import importlib.util
import shutil
import stat
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
sys.dont_write_bytecode=True
sys.path.insert(0,str(ROOT/"model-packs/jvm"))
from packs import outside_checkout, hash_stream

PCM={"size":482560,"sha256":"06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f"}
NOTICE=ROOT/"tests/fixtures/NOTICE.md"
PACKAGE="spike.sdkprobe"

def scratch(path):
    outside_checkout(path)
    if not path.resolve().is_relative_to(Path("/tmp").resolve()):
        raise ValueError("private scratch required")

def verify_pcm(path):
    if not stat.S_ISREG(path.lstat().st_mode):
        raise ValueError("ordinary pinned PCM required")
    with path.open("rb") as stream:
        if hash_stream(stream,PCM["size"])!=PCM:raise ValueError("PCM pin differs")

def prepare(fixture,output):
    scratch(output)
    verify_pcm(fixture)
    output.mkdir(mode=0o700)
    for file in ("build.gradle.kts","settings.gradle.kts",
                 "src/main/AndroidManifest.xml","src/main/kotlin/spike/sdkprobe/SdkProbe.kt"):
        dest=output/file
        dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(HERE/file,dest)
    assets=output/"src/main/assets/tinyasr-fixture"
    assets.mkdir(parents=True)
    shutil.copyfile(fixture,assets/"en.f32le")
    verify_pcm(assets/"en.f32le")
    shutil.copyfile(NOTICE,assets/"NOTICE.md")

def verify(core,apk,aapt2,zipalign):
    scratch(apk)
    spec=importlib.util.spec_from_file_location("android_pack_verify",ROOT/"model-packs/android/verify-apk.py")
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    module.verify(core,apk,consumer_symbol=b"Lspike/sdkprobe/SdkProbe;")
    with zipfile.ZipFile(apk) as archive:
        prefix="assets/tinyasr-fixture/"
        names={n for n in archive.namelist() if n.startswith(prefix) and not n.endswith("/")}
        if names!={prefix+"en.f32le",prefix+"NOTICE.md"}:
            raise ValueError("unexpected fixture asset set")
        with archive.open(prefix+"en.f32le") as stream:
            if hash_stream(stream,PCM["size"])!=PCM:raise ValueError("APK PCM pin differs")
        if archive.read(prefix+"NOTICE.md")!=NOTICE.read_bytes():raise ValueError("fixture notice differs")
    permissions=subprocess.check_output([str(aapt2),"dump","permissions",str(apk)],text=True)
    if permissions.strip()!=f"package: {PACKAGE}":raise ValueError("unexpected manifest permissions")
    badging=subprocess.check_output([str(aapt2),"dump","badging",str(apk)],text=True)
    if "launchable-activity:" in badging:raise ValueError("unexpected launcher")
    manifest=subprocess.check_output([str(aapt2),"dump","xmltree",str(apk),"--file","AndroidManifest.xml"],text=True)
    elements=re.findall(r"^\s+E: ([\w-]+) ",manifest,re.MULTILINE)
    if (elements!=["manifest","uses-sdk","instrumentation","application"] or
        ':name(0x01010003)=".SdkProbe"' not in manifest or
        ':targetPackage(0x01010021)="spike.sdkprobe"' not in manifest):
        raise ValueError("unexpected Android entrypoint")
    subprocess.run([str(zipalign),"-c","-P","16","4",str(apk)],check=True)
    with apk.open("rb") as stream:print("APK",hash_stream(stream,apk.stat().st_size))
    print("PASS exact fixture/model assets, instrumentation-only, no permissions, 16KiB alignment; NOT RUN")

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="command",required=True)
    st=sub.add_parser("prepare")
    for name in ("fixture","output"):st.add_argument("--"+name,type=Path,required=True)
    verify_p=sub.add_parser("verify")
    for name in ("core","apk","aapt2","zipalign"):verify_p.add_argument("--"+name,type=Path,required=True)
    a=p.parse_args()
    if a.command=="prepare":prepare(a.fixture,a.output)
    else:verify(a.core,a.apk,a.aapt2,a.zipalign)
