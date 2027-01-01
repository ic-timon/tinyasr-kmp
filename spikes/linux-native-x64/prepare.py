#!/usr/bin/env python3
"""Prepare source-only Linux x64 Native experiment; no downloads/build/artifacts."""
import argparse
import pathlib
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT/"model-packs/jvm"))
from packs import outside_checkout

HERE = pathlib.Path(__file__).resolve().parent
COORD = "top.aporia.tinyasr:tinyasr-kmp:0.0.1-linux-native-development"


def prepare(out):
    outside_checkout(out)
    if not out.resolve().is_relative_to(pathlib.Path("/tmp").resolve()):
        raise ValueError("new private scratch required")
    if subprocess.check_output(["git","status","--porcelain"],cwd=ROOT):
        raise ValueError("clean committed source required")
    out.mkdir(mode=0o700)
    producer = out/"producer"
    module = producer/"tinyasr-kmp"
    sources = ROOT/"tinyasr-kmp"
    shutil.copytree(sources/"src",module/"src")
    target = module/"src@linuxX64"
    # These production Apple Native files use POSIX/zlib, not CoreCrypto.
    # Preserve actual source bytes; do not copy the Apple-only ModelFs.
    for rel in ("api/PlatformModel.kt","native/NativeTransport.kt","model/RawInflater.kt"):
        dest=target/rel
        dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(sources/"src@appleNative"/rel,dest)
    (target/"BootstrapTarget.kt").write_text(
        'package top.aporia.tinyasr.bootstrap\n\ninternal actual fun bootstrapTarget(): String = "linuxX64"\n')
    (target/"model/ModelFs.kt").write_text(
        'package top.aporia.tinyasr\n\n'
        'internal actual fun modelFs(): ModelFs = throw AsrException.Unsupported("Linux Native ModelStore not implemented")\n')
    original = (sources/"module.yaml").read_text()
    deps = original[original.index("dependencies:"):original.index("test-dependencies:")]
    group, _, version = COORD.split(":")
    (module/"module.yaml").write_text(
        "product:\n  type: kmp/lib\n  platforms: [linuxX64]\n"
        "repositories:\n  - url: mavenLocal\n    publish: true\n"+deps+
        "plugins:\n  tinyasr-build: enabled\n"
        "settings:\n  kotlin:\n    version: 2.5.0\n"
        "  publishing:\n    enabled: true\n    group: "+group+"\n    version: "+version+"\n")
    plugin = producer/"build-sources/tinyasr-build"
    # Existing real Toolchain registration; its function name is historical
    # and does not run any Mac-specific command. It requires the exact
    # native input def and transforms only the binding package.
    shutil.copytree(ROOT/"build-sources/tinyasr-build/src",plugin/"src")
    shutil.copyfile(ROOT/"build-sources/tinyasr-build/module.yaml",plugin/"module.yaml")
    (plugin/"plugin.yaml").write_text(
        "tasks:\n  registerLinuxCinterop:\n"
        "    action: !top.aporia.tinyasr.build.registerMacCinterop\n"
        "      nativeDir: ${module.rootDir}/../native-input\n"
        "      definition: ${taskOutputDir}/tinyasr.def\n"
        "generated:\n  cinteropDefinitions:\n"
        "    - defFile: ${tasks.registerLinuxCinterop.action.definition}\n"
        "      fragment:\n        modifier: \"@linuxX64\"\n")
    (producer/"project.yaml").write_text(
        "modules:\n  - build-sources/tinyasr-build\n  - tinyasr-kmp\n"
        "plugins:\n  - ./build-sources/tinyasr-build\n")
    # Deliberately absent: producer/native-input. No stub or fake archive,
    # and no claim the projection compiles until real tools are present.
    consumer = out/"consumer"
    app = consumer/"app"
    (app/"src").mkdir(parents=True)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    (app/"module.yaml").write_text(
        "product: linux/app\nrepositories:\n  - url: mavenLocal\n"
        "dependencies:\n  - "+COORD+"\nsettings:\n  kotlin:\n    version: 2.5.0\n")
    for file in ("Main.kt","NativePcm.kt"):
        shutil.copyfile(ROOT/"spikes/alpha1-local-maven/consumer/src/macosArm64Main/kotlin"/file,app/"src"/file)
    shutil.copyfile(HERE/"Smoke.kt",app/"src/Smoke.kt")
    for project in (producer, consumer):
        shutil.copy2(ROOT/"kotlin",project/"kotlin")
    print("Prepared source-only Linux x64 projection; native input/toolchain required, no build or inference")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output",type=pathlib.Path)
    prepare(parser.parse_args().output)
