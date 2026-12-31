#!/usr/bin/env python3
"""Inventory trusted exact local Mac core builds, never publish or sign."""
import argparse, hashlib, importlib.util, json, shutil, subprocess, sys, zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
sys.path.insert(0,str(ROOT/"model-packs/jvm"))
from packs import outside_checkout
sys.path.insert(0,str(ROOT/"ci"))
from validate import JAR,NATIVE,RESOURCES,inspect_jar

def load(path):
    spec=importlib.util.spec_from_file_location("native_stage",path)
    m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m

def digest(p):
    if not p.is_file() or p.is_symlink():raise ValueError("ordinary input required")
    with p.open("rb") as f:return {"size":p.stat().st_size,"sha256":hashlib.file_digest(f,"sha256").hexdigest()}

def require(ok,why):
    if not ok:raise ValueError(why)

def inventory(a):
    outside_checkout(a.output)
    require(a.output.resolve().is_relative_to(Path("/tmp").resolve()),"private scratch required")
    paths=subprocess.check_output(["git","ls-files","tinyasr-kmp","native-build","build-sources","kotlin","toolchain.lock.json","upstream.lock","rust-toolchain.toml","project.yaml"],cwd=ROOT,text=True).splitlines()
    inputs={p:digest(ROOT/p) for p in paths}
    for snapshot in (a.jvm_source,a.native_source):
        require(all(digest(snapshot/p)==v for p,v in inputs.items()),"build source differs from current core")
    j=inspect_jar(a.jvm_build/JAR,a.jvm_build/RESOURCES,a.jvm_build/NATIVE)
    main=a.native_build/"tasks/_tinyasr-kmp_compileMacosArm64Debug/tinyasr-kmp.klib"
    interop=a.native_build/"generated/tinyasr-kmp/macosArm64/cinterop/tinyasr-kmp-cinterop-tinyasr.klib"
    n=load(ROOT/"spikes/g2-07-public-native/stage-native.py")
    m,i=n.inspect(main,False),n.inspect(interop,True)
    require(m["unique_name"]=="tinyasr-kmp" and i["unique_name"]=="tinyasr-kmp-cinterop-tinyasr" and i["unique_name"] in m["depends"].split(),"wrong native identity")
    for p in (a.jvm_build/JAR,main,interop):
        with zipfile.ZipFile(p) as z:
            require(not any("io/github/ictimon/tinyasr/audio/" in x or "tinyasr-audio" in x or x.endswith((".tzf",".onnx",".tpar",".gz",".bin")) for x in z.namelist()),"unexpected audio/weight payload")
    a.output.mkdir(mode=0o700)
    # Existing narrow stagers, unchanged artifact bytes and private versions.
    subprocess.run([sys.executable,str(ROOT/"spikes/g2-07-public-jvm/stage-jvm.py"),"--build-dir",str(a.jvm_build),"--repo",str(a.output/"jvm")],check=True)
    subprocess.run([sys.executable,str(ROOT/"spikes/g2-07-public-native/stage-native.py"),"--main",str(main),"--interop",str(interop),"--repo",str(a.output/"native")],check=True)
    notices=("LICENSE","NOTICE","docs/third-party/NOTICE.md","docs/third-party/licenses/tinyasr-source-Apache-2.0.txt")
    # Separate project notices; no model data or public coordinates.
    for name in notices:
        dest=a.output/"notices"/name;dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(ROOT/name,dest)
    files={str(p.relative_to(a.output)):digest(p) for p in sorted(a.output.rglob("*")) if p.is_file()}
    require(len(files)==10,"unexpected local inventory file count")
    manifest={"scope":"private local Mac ARM64 core candidate, NOT release","sourceInputs":{"count":len(inputs),"sha256":hashlib.sha256(json.dumps(inputs,sort_keys=True,separators=(",",":")).encode()).hexdigest()},
              "upstream":json.loads((ROOT/"upstream.lock").read_text())["source"]["commit"],
              "platform":"macos-arm64","cApi":10,"jvm":j,"native":{"main":digest(main),"interop":digest(interop)},
              "coordinates":["org.tinyasr.g2check:tinyasr-kmp-jvm:0.0.1-g2-07","org.tinyasr.g2check:tinyasr-kmp-macosarm64:0.0.1-g2-07-native"],
              "files":files}
    (a.output/"inventory.json").write_text(json.dumps(manifest,indent=2,sort_keys=True)+"\n")

def check(locator,receipt):
    # Receipt is trusted review evidence, not an attestation learned from
    # the candidate itself. Reject extra, missing, changed/version paths.
    trusted=json.loads(receipt.read_text())
    actual_receipt=locator/"inventory.json"
    require(actual_receipt.is_file() and not actual_receipt.is_symlink(),"ordinary local inventory required")
    require(actual_receipt.read_bytes()==receipt.read_bytes(),"local inventory receipt differs")
    want=trusted["files"]
    entries=list(locator.rglob("*"))
    require(not any(p.is_symlink() for p in entries),"unexpected symlink")
    actual={str(p.relative_to(locator)):digest(p) for p in sorted(entries) if p.is_file() and p!=locator/"inventory.json"}
    require(actual==want,"local candidate inventory differs")

if __name__=="__main__":
    if len(sys.argv)==4 and sys.argv[1]=="--check":
        check(Path(sys.argv[2]),Path(sys.argv[3]));print("PASS exact local inventory");sys.exit(0)
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("jvm-source","jvm-build","native-source","native-build","output"):
        p.add_argument("--"+name,type=Path,required=True)
    inventory(p.parse_args())
