#!/usr/bin/env python3
"""Build/inspect actual Mac foreground app and JNI. Never launch or query permission."""
import argparse
import hashlib
import os
import platform
import shutil
import subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parent
FLAGS=["-DMA_ENABLE_ONLY_SPECIFIC_BACKENDS","-DMA_ENABLE_COREAUDIO","-DMA_NO_NULL",
       "-DMA_NO_DECODING","-DMA_NO_ENCODING","-DMA_NO_ENGINE","-DMA_NO_RESOURCE_MANAGER",
       "-DMA_NO_NODE_GRAPH","-DMA_NO_GENERATION","-DMA_NO_RUNTIME_LINKING"]
FRAMEWORKS=["-framework","CoreFoundation","-framework","CoreAudio","-framework","AudioToolbox"]
def run(*cmd):
    print("+"," ".join(map(str,cmd)),flush=True)
    subprocess.run(list(map(str,cmd)),check=True)
def capture(*cmd):
    return subprocess.check_output(list(map(str,cmd)),text=True)
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("output",type=Path)
    p.add_argument("upstream",type=Path)
    a=p.parse_args()
    if platform.system()!="Darwin" or platform.machine()!="arm64":
        p.error("macOS arm64 only")
    if capture("xcodebuild","-version").strip()!="Xcode 27.2\nBuild version 27B52":
        p.error("exact Xcode 27.2 pin required")
    run("python3",ROOT/"verify-miniaudio.py",a.upstream)
    out=a.output.absolute();out.mkdir()
    c=ROOT/"c";jdk=Path(os.environ["JAVA_HOME"])
    cc=["xcrun","clang","-arch","arm64","-std=c11","-O2","-fvisibility=hidden",
        "-Wall","-Wextra","-Werror","-I"+str(c)]
    for name in ("capture_bridge","mac_capture"):
        run(*cc,"-c",c/(name+".c"),"-o",out/(name+".o"))
    run(*cc,*FLAGS,"-I"+str(a.upstream),"-c",c/"mac_miniaudio.c","-o",out/"mac_miniaudio.o")
    run("xcrun","clang","-arch","arm64","-std=c11","-O2","-fvisibility=hidden",*FLAGS,
        "-c",a.upstream/"miniaudio.c","-o",out/"miniaudio.o")
    objects=[out/(name+".o") for name in ("capture_bridge","mac_capture","mac_miniaudio","miniaudio")]
    run("xcrun","ar","rcs",out/"libtinyasr-mac-capture.a",*objects)
    # Exact owner logic, inert injected driver; no mac_miniaudio or frameworks linked.
    for name,sanitizer in (("test-owner",[]),("test-owner-asan",["-fsanitize=address,undefined","-g"])):
        run(*cc,*sanitizer,c/"capture_bridge.c",c/"mac_capture.c",c/"test_mac_capture.c","-pthread","-o",out/name)
        subprocess.run([str(out/name)],timeout=30,check=True,
                       env=dict(os.environ,ASAN_OPTIONS="halt_on_error=1",UBSAN_OPTIONS="halt_on_error=1"))
    # Exact host admission and private-context shim are tested without
    # invoking any AppKit, AVFoundation, CoreAudio or miniaudio function.
    run(*cc,"-I"+str(ROOT/"host"),ROOT/"host/test_foreground_admission.c",
        "-pthread","-o",out/"test-admission")
    subprocess.run([str(out/"test-admission")],timeout=30,check=True)
    run(*cc,*FLAGS,"-I"+str(a.upstream),c/"test_mac_no_device_writes.c",*FRAMEWORKS,"-o",out/"test-no-device-writes")
    subprocess.run([str(out/"test-no-device-writes")],timeout=30,check=True)
    jni=out/"libtinyasr-mac-capture.dylib"
    run(*cc,"-dynamiclib","-I"+str(jdk/"include"),"-I"+str(jdk/"include/darwin"),
        ROOT/"jni/mac_capture_jni.c",*objects,*FRAMEWORKS,
        "-Wl,-install_name,@rpath/libtinyasr-mac-capture.dylib","-o",jni)
    app=out/"TinyASRForegroundValidation.app"
    executable=app/"Contents/MacOS/ForegroundCapture"
    executable.parent.mkdir(parents=True)
    shutil.copyfile(ROOT/"host/Info.plist",app/"Contents/Info.plist")
    run("xcrun","clang","-arch","arm64","-fobjc-arc","-O2","-Wall","-Wextra","-Werror",
        "-I"+str(c),ROOT/"host/ForegroundCapture.m",*objects,*FRAMEWORKS,
        "-framework","AppKit","-framework","AVFoundation","-o",executable)
    run("plutil","-lint",app/"Contents/Info.plist")
    # Local test identity only: no Developer ID, certificate, entitlements or
    # distribution signing. No permission or app launch from this script.
    run("codesign","--force","--sign","-","--timestamp=none",app)
    run("codesign","--verify","--strict",app)
    for binary in (jni,executable):
        if capture("xcrun","lipo","-archs",binary).strip()!="arm64":raise ValueError("wrong arch")
        print(capture("xcrun","otool","-L",binary))
        print(hashlib.sha256(binary.read_bytes()).hexdigest(),binary)
    exported={line.split()[-1] for line in capture("xcrun","nm","-gU",jni).splitlines() if line.strip()}
    expected={"_Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_"+name for name in
              ("version","prepare","start","read","status","seal","abort","close")}
    if {name for name in exported if name.startswith("_Java_")}!=expected:
        raise ValueError("unexpected JNI exports")
    print("PASS actual Mac capture link + local app bundle inspection; APP NOT LAUNCHED")
if __name__=="__main__":main()
