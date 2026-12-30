#!/usr/bin/env python3
"""Bundle dedicated local JVM foreground harness. Does not launch the app."""
import argparse, hashlib, os, plistlib, shutil, subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parent
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("output",type=Path)
p.add_argument("kotlin_build",type=Path)
p.add_argument("native_build",type=Path)
p.add_argument("m2_cache",type=Path)
a=p.parse_args()
def run(*cmd): subprocess.run([str(x) for x in cmd],check=True)
def digest(path): return hashlib.sha256(path.read_bytes()).hexdigest()
jdk=Path(os.environ["JAVA_HOME"]).resolve()
for name in ("JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS"):
    if name in os.environ:p.error("ambient JVM options present; use an explicitly clean local build environment")
release=(jdk/"release").read_text()
if 'JAVA_VERSION="21.0.12"' not in release or 'IMPLEMENTOR="Eclipse Adoptium"' not in release or 'IMPLEMENTOR_VERSION="Temurin-21.0.12+8"' not in release:
    p.error("exact local Temurin 21.0.12 JDK required")
libjvm=(jdk/"lib/server/libjvm.dylib").resolve()
if not libjvm.is_file():p.error("missing verified local libjvm")
print("local libjvm SHA256",digest(libjvm),flush=True)
assert subprocess.check_output(["xcodebuild","-version"],text=True).strip()=="Xcode 27.2\nBuild version 27B52"
out=a.output.absolute();out.mkdir()
app=out/"TinyASRJvmForegroundValidation.app"
res=app/"Contents/Resources";res.mkdir(parents=True)
exe=app/"Contents/MacOS/ForegroundCapture";exe.parent.mkdir()
plist=plistlib.loads((ROOT/"host/Info.plist").read_bytes())
plist["CFBundleIdentifier"]="io.github.ictimon.tinyasr.jvm-foreground-validation"
plist["CFBundleName"]="TinyASR JVM Foreground Validation"
plist["NSMicrophoneUsageDescription"]="Explicit TinyASR JVM five-second 16 kHz microphone validation. Only aggregate frame count and RMS; no saved or transmitted audio."
(app/"Contents/Info.plist").write_bytes(plistlib.dumps(plist))
files={
 "audio-jvm.jar": a.kotlin_build/"tasks/_audio_jarJvm/audio-jvm.jar",
 "core-contract-jvm.jar": a.kotlin_build/"tasks/_core-contract_jarJvm/core-contract-jvm.jar",
 "kotlin-stdlib.jar": a.m2_cache/"org/jetbrains/kotlin/kotlin-stdlib/2.5.0/kotlin-stdlib-2.5.0.jar",
 "coroutines.jar": a.m2_cache/"org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.10.2/kotlinx-coroutines-core-jvm-1.10.2.jar",
 "annotations.jar": a.m2_cache/"org/jetbrains/annotations/23.0.0/annotations-23.0.0.jar",
 "libtinyasr-mac-capture.dylib":a.native_build/"libtinyasr-mac-capture.dylib"}
for name,source in files.items():
    if not source.is_file():p.error(f"missing pinned local artifact: {source}")
    shutil.copyfile(source,res/name)
(res/"native.sha256").write_text(digest(res/"libtinyasr-mac-capture.dylib")+"\n")
cc=["xcrun","clang","-arch","arm64","-fobjc-arc","-O2","-Wall","-Wextra","-Werror",
    "-I"+str(ROOT/"c"),"-I"+str(jdk/"include"),"-I"+str(jdk/"include/darwin"),
    "-DTC_EXPECTED_JVM_PATH="+chr(34)+str(libjvm)+chr(34),
    "-L"+str(jdk/"lib/server"),"-Wl,-rpath,"+str(jdk/"lib/server"),"-ljvm","-framework","Foundation"]
run(*cc,"-DTC_JVM_FOREGROUND",ROOT/"host/ForegroundCapture.m",ROOT/"host/jvm_foreground_host.m",
    "-framework","AppKit","-framework","AVFoundation","-o",exe)
run(*cc,"-DTC_JVM_SMOKE",ROOT/"host/jvm_foreground_host.m","-o",out/"embedded-smoke")
# This is a separate CLI executable: no AppKit/AVFoundation, no capture token,
# only exact JVM classloading, JNI registration and invalid-token probe.
subprocess.run([str(out/"embedded-smoke"),str(res)],check=True,timeout=60)
for name in ("JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS"):
    for value in ("","-Dtinyasr.ambient.probe=benign-marker"):
        result=subprocess.run([str(out/"embedded-smoke"),str(res)],
            env=dict(os.environ,**{name:value}),capture_output=True,text=True,timeout=15)
        if result.returncode!=1 or result.stdout.strip()!="Ambient JVM options present; JVM not created. No capture attempted." or result.stderr:
            raise RuntimeError("ambient JVM options were not rejected before invocation")
print("PASS six harmless present/empty ambient option probes, no values printed or VM creation")
run("plutil","-lint",app/"Contents/Info.plist")
run("codesign","--verify","--strict",res/"libtinyasr-mac-capture.dylib")
run("codesign","--force","--sign","-","--timestamp=none",app)
run("codesign","--verify","--strict",app)
for path in (exe,*sorted(res.iterdir())):
    print(digest(path),path.name)
print("PASS local JVM app assembled and inspected; APP NOT LAUNCHED")
