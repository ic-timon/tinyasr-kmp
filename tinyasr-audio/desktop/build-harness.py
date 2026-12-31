#!/usr/bin/env python3
"""Build synthetic-only C/JNI/static artifacts; no driver/backend/device calls."""
import argparse
import os
import platform
import re
import subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parent
def run(*cmd):
    print("+"," ".join(map(str,cmd)),flush=True)
    subprocess.run(list(map(str,cmd)),check=True)
def captured(*cmd):
    print("+"," ".join(map(str,cmd)),flush=True)
    output=subprocess.check_output(list(map(str,cmd)),text=True)
    print(output,end="")
    return output
def dependencies(binary):
    output=captured("xcrun","otool","-L",binary)
    return {line.strip().split(" (compatibility version",1)[0]
            for line in output.splitlines()[1:]}
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("output",type=Path)
    p.add_argument("--candidate",type=Path,help="compile/link unexecuted scratch-only exact upstream candidate")
    a=p.parse_args()
    if platform.system()!="Darwin" or platform.machine()!="arm64":
        p.error("validated build host is macOS arm64 only")
    xcode=subprocess.check_output(["xcodebuild","-version"],text=True).strip()
    if xcode!="Xcode 27.2\nBuild version 27B52":p.error("exact Xcode 27.2 pin required")
    out=a.output.absolute()
    out.mkdir()
    c=ROOT/"c"
    cc=["xcrun","clang","-arch","arm64","-std=c11","-O2","-fvisibility=hidden",
        "-Wall","-Wextra","-Werror","-I"+str(c)]
    obj=out/"capture_bridge.o"
    run(*cc,"-c",c/"capture_bridge.c","-o",obj)
    run("xcrun","ar","rcs",out/"libtinyasr-capture-fake.a",obj)
    run(*cc,"-DTC_TEST_READ_BARRIER",c/"test_capture.c",c/"capture_bridge.c",
        "-pthread","-o",out/"capture-test")
    # Actual sanitizer harness additionally builds callback and ownership code
    # with ASan+UBSan; no device library linked into either runnable test.
    run(*cc,"-DTC_TEST_READ_BARRIER","-fsanitize=address,undefined","-g",c/"test_capture.c",c/"capture_bridge.c",
        "-pthread","-o",out/"capture-test-sanitized")
    jdk=Path(os.environ["JAVA_HOME"])
    run(*cc,"-dynamiclib","-I"+str(jdk/"include"),"-I"+str(jdk/"include/darwin"),
        ROOT/"jni/capture_jni.c",obj,"-Wl,-install_name,@rpath/libtinyasr-capture-fake.dylib",
        "-o",out/"libtinyasr-capture-fake.dylib")
    for exe in ("capture-test","capture-test-sanitized"):
        env=dict(os.environ,ASAN_OPTIONS="halt_on_error=1",UBSAN_OPTIONS="halt_on_error=1")
        subprocess.run([str(out/exe)],check=True,timeout=30,env=env)
    jni=out/"libtinyasr-capture-fake.dylib"
    if captured("xcrun","lipo","-archs",jni).strip()!="arm64":
        raise ValueError("wrong synthetic JNI architecture")
    if dependencies(jni)!={"@rpath/libtinyasr-capture-fake.dylib","/usr/lib/libSystem.B.dylib"}:
        raise ValueError("unexpected synthetic JNI dependency (candidate must not be linked)")
    names=set(line.split()[-1] for line in captured("xcrun","nm","-gU",jni).splitlines() if line.strip())
    c_names={"_tc_"+x for x in ("version","create_fake","start","fake_push","read","status","seal","abort","close")}
    jni_names={"_Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_"+x for x in
               ("version","create","start","pushFake","read","status","seal","abort","close")}
    if names!=c_names|jni_names:raise ValueError("unexpected synthetic JNI exports")
    # Checked host object only: callback machine code contains no branch
    # with link to any function. Not a claim about upstream/other compilers.
    disassembly=subprocess.check_output(["xcrun","otool","-tvV",str(obj)],text=True)
    callback=re.search(r"^_tc_capture_callback:\n(.*?)(?=^_[^:\n]+:|\Z)",disassembly,re.M|re.S)
    if not callback or re.search(r"\sbl(?:r)?\s",callback.group(1)):
        raise ValueError("unexpected callback branch-with-link; review native realtime path")
    print("PASS exact arm64 synthetic JNI exports/dependency and callback has no branch-with-link")
    if a.candidate:
        run("python3",ROOT/"verify-miniaudio.py",a.candidate)
        flags=["-DMA_ENABLE_ONLY_SPECIFIC_BACKENDS","-DMA_ENABLE_COREAUDIO","-DMA_NO_NULL",
               "-DMA_NO_DECODING","-DMA_NO_ENCODING","-DMA_NO_ENGINE","-DMA_NO_RESOURCE_MANAGER",
               "-DMA_NO_NODE_GRAPH","-DMA_NO_GENERATION","-DMA_NO_RUNTIME_LINKING"]
        # Upstream separate translation unit: warnings are evidence, not
        # modified third-party bytes. No external codec or other backend.
        run("xcrun","clang","-arch","arm64","-std=c11","-O2","-fvisibility=hidden",*flags,
            "-c",a.candidate/"miniaudio.c","-o",out/"miniaudio-candidate.o")
        run(*cc,*flags,"-I"+str(a.candidate),"-c",c/"miniaudio_candidate.c","-o",out/"candidate-adapter.o")
        # Compile/link and inspect only; never execute or load this artifact.
        run("xcrun","clang","-arch","arm64","-dynamiclib",obj,out/"miniaudio-candidate.o",
            out/"candidate-adapter.o","-framework","CoreFoundation","-framework","CoreAudio",
            "-framework","AudioToolbox","-o",out/"libcandidate-not-for-use.dylib")
        candidate=out/"libcandidate-not-for-use.dylib"
        expected={str(candidate),"/usr/lib/libSystem.B.dylib",
                  "/System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation",
                  "/System/Library/Frameworks/CoreAudio.framework/Versions/A/CoreAudio",
                  "/System/Library/Frameworks/AudioToolbox.framework/Versions/A/AudioToolbox"}
        if dependencies(candidate)!=expected:raise ValueError("unexpected candidate system dependencies")
        print("PASS candidate fixed source/API compile+link; NOT LOADED or executed")
if __name__=="__main__":main()
