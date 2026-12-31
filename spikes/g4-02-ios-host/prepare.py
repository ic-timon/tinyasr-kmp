#!/usr/bin/env python3
"""Ordinary UIKit Objective-C host linking a private K/N SDK probe framework."""
import argparse
import importlib.util
import json
import plistlib
import shutil
import subprocess
import sys
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
BUNDLE="io.github.ictimon.tinyasr.normal-host-probe"
FRAMEWORK="TinyAsrHostProbe"


def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path)
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    return module


def prepare(a):
    packs=load("apple_packs",ROOT/"model-packs/apple/packs.py")
    packs.outside_checkout(a.output)
    if not a.output.resolve().is_relative_to(Path("/tmp").resolve()):
        raise ValueError("private scratch output required")
    bundle_id=BUNDLE+("-diagnostic" if a.diagnostic else "")
    receipt=json.loads((a.prior_app/"app-receipt.json").read_text())
    a.output.mkdir(mode=0o700)
    libs=[]
    for name,want in receipt["dependencies"].items():
        path=a.prior_app/"libraries"/name
        if path.is_symlink() or packs.digest(path)!=want:raise ValueError("prior verified KLIB differs")
        libs.append(path)
    framework_dir=a.output/"framework";framework_dir.mkdir()
    argv=[str(a.konanc),"-target","ios_simulator_arm64","-produce","framework","-o",
          str(framework_dir/FRAMEWORK),"-module-name",FRAMEWORK,
          "-Xbinary=bundleId=io.github.ictimon.tinyasr.normal-host-probe.framework"]
    for lib in libs:argv.extend(["-library",str(lib)])
    argv.extend([str(Path(__file__).with_name("SdkProbe.kt")),str(ROOT/"spikes/g3-04-auto/platforms/NativePcm.kt")])
    subprocess.run(argv,check=True)
    framework=framework_dir/(FRAMEWORK+".framework")
    parser=packs.load_module("apple_mobile",ROOT/"native-build/apple-mobile.py")
    platform,minimum=parser.object_platform((framework/FRAMEWORK).read_bytes(),6)
    if (platform,minimum)!=(7,0x000f0000):raise ValueError("incorrect simulator framework slice/minimum")
    app=a.output/"TinyAsrNormalHost.app";app.mkdir()
    info={"CFBundleIdentifier":bundle_id,"CFBundleName":"TinyASR Normal Host",
          "CFBundleDisplayName":"TinyASR Normal Host","CFBundleExecutable":"TinyAsrNormalHost",
          "CFBundlePackageType":"APPL","CFBundleVersion":"1","CFBundleShortVersionString":"1.0",
          "CFBundleSupportedPlatforms":["iPhoneSimulator"],"MinimumOSVersion":"15.0",
          "LSRequiresIPhoneOS":True,"UIDeviceFamily":[1,2],"UILaunchScreen":{},
          "UIApplicationSceneManifest":{"UIApplicationSupportsMultipleScenes":False,
           "UISceneConfigurations":{"UIWindowSceneSessionRoleApplication":[{
              "UISceneConfigurationName":"TinyASR Probe",
              "UISceneDelegateClassName":"TinyASRProbeSceneDelegate"}]}}}
    (app/"Info.plist").write_bytes(plistlib.dumps(info))
    original=a.prior_app/"TinyAsrSDKProbe.app"
    pcm=original/"en.f32le"
    if packs.digest(pcm)!=receipt["pcm"]:raise ValueError("prior public PCM differs")
    shutil.copyfile(pcm,app/"en.f32le")
    packs.selected_resources(a.stage,("common","latin"),app,False)
    for name,want in receipt["models"].items():
        part="latin" if name=="en-es-it-pt.tzf.gz" else "common"
        if packs.digest(app/"TinyASRModels"/(part+".bundle")/name)!=want:raise ValueError("resource pin differs")
    (app/"Frameworks").mkdir()
    installed=app/"Frameworks"/framework.name
    shutil.copytree(framework,installed,symlinks=True)
    sdk=subprocess.check_output(["/usr/bin/xcrun","--sdk","iphonesimulator","--show-sdk-path"],text=True).strip()
    clang=subprocess.check_output(["/usr/bin/xcrun","--sdk","iphonesimulator","--find","clang"],text=True).strip()
    exe=app/"TinyAsrNormalHost"
    subprocess.run([clang,"-target","arm64-apple-ios15.0-simulator","-isysroot",sdk,
                    "-fobjc-arc","-F",str(framework_dir),"-framework",FRAMEWORK,"-framework","UIKit",
                    "-framework","Foundation","-Wl,-rpath,@executable_path/Frameworks",
                    str(Path(__file__).with_name("Host.m")),"-o",str(exe)],check=True)
    if parser.object_platform(exe.read_bytes(),2)!=(7,0x000f0000):raise ValueError("wrong simulator host slice/minimum")
    # Code-sign only the newly assembled private simulator framework/app ad-hoc.
    for path in (installed,app):
        subprocess.run(["/usr/bin/codesign","--force","--sign","-","--timestamp=none",str(path)],check=True)
    subprocess.run(["/usr/bin/codesign","--verify","--strict","--deep",str(app)],check=True)
    report={"bundle":bundle_id,"platform":7,"minimum":0x000f0000,
        "framework":packs.digest(installed/FRAMEWORK),"executable":packs.digest(exe),
        "sdkDependencies":receipt["dependencies"],"pcm":receipt["pcm"],"models":receipt["models"]}
    (a.output/"host-receipt.json").write_text(json.dumps(report,indent=2,sort_keys=True)+"\n")
    print("ordinary UIKit host and framework verified",report["executable"],report["framework"])


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("prior-app","stage","konanc","output"):p.add_argument("--"+name,type=Path,required=True)
    p.add_argument("--diagnostic",action="store_true",help="explicit new local diagnostic identity, preserve previous app data")
    prepare(p.parse_args())
