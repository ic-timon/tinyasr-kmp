#!/usr/bin/env python3
"""Package exact Native foreground validation binary; never launch GUI."""
import argparse, hashlib, plistlib, shutil, subprocess
from pathlib import Path
ROOT=Path(__file__).resolve().parent
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("native_build",type=Path)
a=p.parse_args()
def run(*cmd):subprocess.run([str(x) for x in cmd],check=True)
src=a.native_build/"tasks/_native-app_linkMacosArm64Debug/native-app.kexe"
out=a.output.absolute();out.mkdir()
app=out/"TinyASRNativeForegroundValidation.app"
exe=app/"Contents/MacOS/ForegroundCapture";exe.parent.mkdir(parents=True)
shutil.copyfile(src,exe);exe.chmod(0o755)
plist=plistlib.loads((ROOT/"host/Info.plist").read_bytes())
plist["CFBundleIdentifier"]="io.github.ictimon.tinyasr.native-foreground-validation"
plist["CFBundleName"]="TinyASR Native Foreground Validation"
plist["NSMicrophoneUsageDescription"]="Explicit TinyASR Native five-second 16 kHz microphone validation. Only aggregate frame count and RMS; no saved or transmitted audio."
(app/"Contents/Info.plist").write_bytes(plistlib.dumps(plist))
run("plutil","-lint",app/"Contents/Info.plist")
run("codesign","--force","--sign","-","--timestamp=none",app)
run("codesign","--verify","--strict",app)
if subprocess.check_output(["xcrun","lipo","-archs",str(exe)],text=True).strip()!="arm64":
    p.error("expected exact arm64 host")
# Separate unbundled exact executable copy; explicit CLI smoke avoids all
# UI/device functions and tests real Kotlin foreign-thread callback.
smoke=out/"embedded-native-smoke"
shutil.copyfile(exe,smoke);smoke.chmod(0o755)
r=subprocess.run([str(smoke),"--no-device-smoke"],capture_output=True,text=True,timeout=30)
if r.returncode!=0 or r.stdout.strip()!="PASS Native static invalid-token and synthetic task via distinct C worker":
    raise RuntimeError("Native CLI smoke failed: "+r.stdout+r.stderr)
print(r.stdout.strip())
print(subprocess.check_output(["xcrun","otool","-L",str(exe)],text=True))
print(hashlib.sha256(exe.read_bytes()).hexdigest(),exe.name)
print("PASS local Native app package; GUI NOT LAUNCHED")
