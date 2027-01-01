#!/usr/bin/env python3
"""Fresh ephemeral Mac ARM64 JVM development candidate; never an attestation."""
import importlib.util
import json
import os
import platform
import re
import shutil
import stat
import struct
import subprocess
import sys
import zipfile
from pathlib import Path
from types import SimpleNamespace

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT/"native-build"))
import build as b
sys.path.insert(0, str(ROOT/"ci"))
import validate as ci

COORD="org.tinyasr.macoscheck:tinyasr-kmp:0.0.1-development"
TARGET="macos-arm64"
PREFIX="tinyasr/runtime/macos-arm64/"
LIBRARY="libtinyasr-jni.dylib"
DEPENDENCIES={"@rpath/"+LIBRARY, "/usr/lib/libSystem.B.dylib",
              "/System/Library/Frameworks/Security.framework/Versions/A/Security",
              "/System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation"}


def module(name,path):
    spec=importlib.util.spec_from_file_location(name,path)
    obj=importlib.util.module_from_spec(spec);spec.loader.exec_module(obj)
    return obj


def build_native(work,checkout):
    # Do not call the production strict jni-link/jvm-package path with a
    # candidate. Here only a fresh build owned by this process/run can be
    # used; no caller archive/manifest, existing output or learned trust.
    src=work/"pinned"
    out=work/"native"
    b.require(not src.exists() and not out.exists(),"fresh candidate workspace required")
    rust,_,_,_=b.rust_toolchain(ci.LOCK)
    b.prepare(checkout,src,ci.UPSTREAM,rust)
    b.verify_source(src,ci.UPSTREAM)
    args=SimpleNamespace(source=src,output=out,target=TARGET,verify_only=False,
                         upstream_lock=ROOT/"upstream.lock",toolchain_lock=ROOT/"toolchain.lock.json",
                         rust_toolchain=ROOT/"rust-toolchain.toml")
    b.build(args,ci.UPSTREAM,ci.LOCK)
    archive=out/"libtinyasr.a"
    observed=b.identity(archive)
    # Fresh build verified the isolated compiler output before any native
    # ABI probe. Independently recheck current input identity and observed
    # archive bytes/shape/export/ABI receipt before this development link.
    core,probe,_,_,clang,nm,sdk=b.tool_identity(ci.LOCK,TARGET)
    inputs=b.build_key(args,ci.UPSTREAM,ci.LOCK,core)
    manifest=b.verify_output(out,inputs,TARGET,nm,observed,probe)
    b.require(manifest["files"]["libtinyasr.a"]==observed and manifest["link_probe"]=={"abi_runtime":10},
              "fresh candidate observed archive/ABI differs")
    key=b.key(inputs)
    names=module("strict_jni_symbols",ROOT/"native-build/jni-link.py")
    exports=work/"exports.txt"
    exports.write_text("\n".join("_"+name for name in sorted(names.NAMES))+"\n")
    lib=work/LIBRARY
    java=Path(os.environ["JAVA_HOME"])
    b.require((java/"include/jni.h").is_file() and (java/"include/darwin/jni_md.h").is_file(),"missing pinned JNI headers")
    bridge=ROOT/"native-build/jni/bridge.c"
    b.require(b.identity(archive)==observed,"candidate archive changed")
    b.run([clang,"-std=c11","-O2","-Wall","-Wextra","-Werror","-fPIC","-fvisibility=hidden",
           "-I",out/"include","-arch","arm64","-isysroot",sdk,"-I",java/"include","-I",java/"include/darwin",
           "-dynamiclib",bridge,"-Xlinker","-force_load","-Xlinker",archive,
           "-framework","Security","-framework","CoreFoundation",
           "-install_name","@rpath/"+LIBRARY,"-Wl,-S",
           "-Xlinker","-exported_symbols_list","-Xlinker",exports,"-o",lib])
    b.require(b.identity(archive)==observed,"candidate archive changed during link")
    b.require(b.run(["xcrun","lipo","-archs",lib],capture=True)=="arm64","candidate dylib architecture")
    with lib.open("rb") as stream:
        header=stream.read(16)
    b.require(len(header)==16 and struct.unpack("<IIII",header)[:2]==(0xfeedfacf,0x0100000c)
              and struct.unpack("<IIII",header)[3]==6,"candidate not thin arm64 Mach-O dylib")
    b.require(names.jni_symbols(nm,TARGET,lib)==names.NAMES,"candidate JNI exports differ")
    b.require(b.run(["xcrun","otool","-D",lib],capture=True).splitlines()[1:]==["@rpath/"+LIBRARY],
              "candidate dylib install name differs")
    actual=[line.strip().split(" (compatibility version",1)[0]
            for line in b.run(["xcrun","otool","-L",lib],capture=True).splitlines()[1:]]
    b.require(len(actual)==len(set(actual)) and set(actual)==DEPENDENCIES,"candidate dylib dependencies differ")
    load_commands=b.run(["xcrun","otool","-l",lib],capture=True)
    b.require(not re.search(r"(?m)^\s*cmd LC_RPATH\s*$",load_commands),"unexpected candidate dylib rpath")
    # Verify the existing linker-generated arm64 ad-hoc signature; not
    # publisher signing or notarization, no credentials/explicit signing.
    b.run(["/usr/bin/codesign","--verify","--strict",lib])
    detail=subprocess.check_output(["/usr/bin/codesign","-dv","--verbose=4",str(lib)],
                                   text=True,stderr=subprocess.STDOUT)
    b.require("Signature=adhoc" in detail and "TeamIdentifier=not set" in detail,
              "candidate lacks expected local ad-hoc signature")
    provenance={"source":ci.UPSTREAM["source"]["commit"],"sourceTree":ci.UPSTREAM["source"]["tree"],
                "target":TARGET,"inputKey":key,"archive":observed,"members":manifest["members"],
                "cExports":len(manifest["exports"]),"jniExports":len(names.NAMES),"abiProbe":10,
                "bridge":b.identity(bridge),"dylib":b.identity(lib),
                "rust":core["rustc"],"cargo":core["cargo"],"xcode":probe["xcode"],
                "clang":probe["clang"],"dependencies":sorted(actual),
                "adHocIntegrityOnly":True}
    print("MAC DEVELOPMENT PROVENANCE (unsigned observed, not release attestation)",
          json.dumps(provenance,sort_keys=True),flush=True)
    return lib,observed["sha256"],key


def inspect_jar(jar,lib,archive_sha,key):
    with zipfile.ZipFile(jar) as z:
        infos=z.infolist();paths=[i.filename for i in infos]
        b.require(len(paths)==len(set(paths)),"duplicate JAR path")
        b.require(all(not i.flag_bits&1 and not p.startswith("/") and "\\" not in p and
                      ".." not in p.split("/") and not stat.S_ISLNK(i.external_attr>>16)
                      for p,i in zip(paths,infos)),"unsafe JAR entry")
        pair={PREFIX+LIBRARY,PREFIX+"manifest.txt"}
        b.require({p for p in paths if p.startswith("tinyasr/runtime/") and not p.endswith("/")}==pair,
                  "wrong Mac resource pair")
        b.require(not any((p.lower().endswith((".tzf",".onnx",".tpar",".bin",".a",".so",".dll",".gz",
                                               ".jnilib",".dylib",".weights",".model")) and p not in pair)
                          or re.search(r"(?:^|/)(?:[^/]*Test|JniTestBindings)(?:\$[^/]*)?\.class$",p)
                          for p in paths),"unexpected native/model/test payload")
        expected=(f"format=1\nplatform={TARGET}\nabi=10\nsize={lib.stat().st_size}\n"
                  f"sha256={b.digest(lib)}\narchiveKey={key}\narchiveSha256={archive_sha}\n").encode("ascii")
        b.require(z.read(PREFIX+"manifest.txt")==expected and z.read(PREFIX+LIBRARY)==lib.read_bytes(),
                  "observed development resource bytes differ")


def main():
    b.require(platform.system()=="Darwin" and platform.machine()=="arm64","wrong Mac development host")
    b.require(os.environ.get("GITHUB_ACTIONS")=="true","hosted ephemeral development runner required")
    work=Path(sys.argv[1]).resolve()
    runner=Path(os.environ["RUNNER_TEMP"]).resolve()
    b.require(work.is_relative_to(runner) and work!=runner,"private runner scratch required")
    work.mkdir(mode=0o700)
    ci.require_clean_checkout()
    env=ci.env_for(work,"macos-jvm-development")
    ci.preflight("macos-jvm",env)
    checkout=work/"source"
    ci.fetch_source(checkout)
    lib,archive_sha,key=build_native(work,checkout)
    shared=module("jvm_shared",ROOT/"spikes/linux-x64-jvm/run.py")
    jar=shared.stage(work,lib,archive_sha,key,env,"arm64",os_id="macos",coordinate=COORD)
    inspect_jar(jar,lib,archive_sha,key)
    root=shared.fixtures(work)
    consumer=work/"consumer";app=consumer/"app";(app/"src").mkdir(parents=True)
    shared.copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    template=(ROOT/"spikes/alpha1-local-maven/jvm-consumer.module.yaml").read_text()
    (app/"module.yaml").write_text(template.replace("top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1",COORD))
    shutil.copy2(ROOT/"spikes/alpha1-local-maven/consumer/src/jvmMain/kotlin/Main.kt",app/"src/Main.kt")
    shutil.copy2(Path(__file__).with_name("Smoke.kt"),app/"src/Smoke.kt")
    env["TINYASR_PUBLIC_FIXTURES"]=str(root)
    # No Cargo/native compiler use by the ordinary consumer.
    for name in ("TINYASR_RUST_TOOLCHAIN_DIR","RUSTUP_HOME","CARGO_HOME"):
        env.pop(name,None)
    env["PATH"]="/usr/bin:/bin:/usr/sbin:/sbin"
    output=shared.run(*shared.cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),
                      cwd=consumer,env=env,capture=True)
    print(output)
    b.require(output.count("PASS Mac ARM64 ordinary ABI10 FILE17 LIVE17 CLOSE")==1,"runtime receipt missing")
    ci.summary("PASS standard hosted Mac ARM64 ordinary SDK FILE/LIVE/close: fresh observed development candidate only; strict archive attestation, release and other targets NOT PASSED.")


if __name__=="__main__":
    main()
