#!/usr/bin/env python3
"""Create a Mac-only scratch projection; actual SDK source bytes unchanged."""
import argparse, pathlib, shutil, subprocess, sys, tarfile
from io import BytesIO
ROOT=pathlib.Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
sys.path.insert(0,str(ROOT/"model-packs/jvm"))
from packs import outside_checkout

def prepare(out, publication_shape=False):
    outside_checkout(out)
    if not out.resolve().is_relative_to(pathlib.Path("/tmp").resolve()):raise ValueError("private scratch required")
    if subprocess.check_output(["git","status","--porcelain"],cwd=ROOT):raise ValueError("clean committed source required")
    out.mkdir(mode=0o700)
    data=subprocess.check_output(["git","archive","HEAD"],cwd=ROOT)
    with tarfile.open(fileobj=BytesIO(data)) as tar:tar.extractall(out,filter="data")
    p=out/"project.yaml";p.write_text(p.read_text().replace("  - tinyasr-audio\n",""))
    p=out/"tinyasr-kmp/module.yaml"
    s=p.read_text().replace("[jvm, android, macosArm64, iosArm64, iosSimulatorArm64, wasmJs]","[jvm, macosArm64]").replace("aliases:\n  jni: [jvm, android]\n  appleNative: [macosArm64, iosArm64, iosSimulatorArm64]\n","").replace("dependencies:\n","repositories:\n  - url: mavenLocal\n    publish: true\ndependencies:\n",1).replace("enabled: false","enabled: true\n    group: top.aporia.tinyasr\n    version: 0.1.0-alpha.1")
    if publication_shape:
        s=s.replace("    pom:\n","""    publishSources: true
    signArtifacts: false
    pom:
      name: TinyASR KMP
      description: Kotlin Multiplatform SDK for offline TinyASR speech recognition.
      url: https://github.com/ic-timon/tinyasr-kmp
      developers:
        - id: ic-timon
          name: ic-timon
          url: https://github.com/ic-timon
      scm:
        url: https://github.com/ic-timon/tinyasr-kmp
""")
    p.write_text(s)
    root=p.parent
    for old,new in (("src@jni","src@jvm"),("src@appleNative","src@macosArm64")):
        for f in (root/old).rglob("*.kt"):
            dest=root/new/f.relative_to(root/old)
            if dest.exists():raise ValueError("overlapping fragment")
            dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(f,dest)
        shutil.rmtree(root/old)
    p=out/"build-sources/tinyasr-build/plugin.yaml";s=p.read_text()
    p.write_text(s[:s.index("generated:")]+"""generated:
  resources:
    - directory: ${tasks.packageJvm.action.outputDir}
      fragment:
        modifier: "@jvm"
  cinteropDefinitions:
    - defFile: ${tasks.registerMacCinterop.action.definition}
      fragment:
        modifier: "@macosArm64"
""")
if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("output",type=pathlib.Path);p.add_argument("--publication-shape",action="store_true")
    a=p.parse_args();prepare(a.output,a.publication_shape)
