#!/usr/bin/env python3
"""Windows x64 real hosted SDK development candidate (unsigned, local-only)."""
import json
import os
import platform
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"spikes/linux-x64-jvm"))
import run as shared
b, ci = shared.b, shared.ci
TARGET="x86_64-pc-windows-msvc"
COORD="top.aporia.tinyasr:tinyasr-kmp:0.0.1-windows-development"


def build_native(work, checkout):
    lock=ci.UPSTREAM
    rust=Path(os.environ["TINYASR_RUST_TOOLCHAIN_DIR"]).resolve()
    rustc=rust/"bin/rustc.exe"; cargo=rust/"bin/cargo.exe"
    rustver=shared.run(rustc,"-Vv",capture=True)
    cargover=shared.run(cargo,"-V",capture=True)
    b.require("rustc "+ci.LOCK["host_validated"]["rust"][:-1]+" " in rustver and
              "host: "+TARGET in rustver and "cargo "+ci.LOCK["host_validated"]["cargo"][:-1]+" " in cargover,
              "wrong pinned Rust toolchain")
    b.require(Path(shared.run(rustc,"--print","sysroot",capture=True)).resolve()==rust,"wrong Rust sysroot")
    b.require(shared.run("git","-C",checkout,"rev-parse","HEAD",capture=True)==lock["source"]["commit"] and
              shared.run("git","-C",checkout,"rev-parse","HEAD^{tree}",capture=True)==lock["source"]["tree"],"wrong source checkout")
    source=work/"pinned"; source.mkdir()
    for name,expected in b.source_manifest(lock).items():
        if name=="Cargo.lock": continue
        original=checkout/name
        b.require(original.is_file() and not original.is_symlink(),"source path")
        dest=source/name; dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(original,dest)
        b.require(b.identity(dest)==expected,"source pin: "+name)
    b.reject_ambient_cargo_config(source)
    flags=[x.format(source=source,work=work,rust_lexical=rust,rust_dir=rust) for x in b.RUST_FLAGS]
    # Explicit VC environment from the preinstalled runner toolchain only.
    env={k:v for k,v in os.environ.items() if k.upper() in {"PATH","SYSTEMROOT","WINDIR","COMSPEC","PATHEXT","INCLUDE","LIB","LIBPATH","VCTOOLSINSTALLDIR","WINDOWSSDKDIR","WINDOWSSDKVERSION"}}
    env.update(HOME=str(work/"home"),USERPROFILE=str(work/"home"),TEMP=str(work),TMP=str(work),
               CARGO_HOME=str(work/"cargo"),CARGO_TARGET_DIR=str(work/"target"),RUSTC=str(rustc),
               CARGO_NET_OFFLINE="true",CARGO_INCREMENTAL="0",SOURCE_DATE_EPOCH="0",CARGO_ENCODED_RUSTFLAGS="\x1f".join(flags))
    (work/"home").mkdir()
    shared.run(cargo,"generate-lockfile","--offline",cwd=source,env=env)
    b.verify_source(source,lock)
    shared.run(cargo,*b.CARGO_ARGS,"--target",TARGET,cwd=source,env=env)
    archive=work/"target"/TARGET/"release/tinyasr.lib"
    b.require(archive.is_file(),"missing MSVC archive")
    symbols=shared.run("dumpbin","/nologo","/linkermember:1",archive,capture=True)
    exports={x for x in re.findall(r"\b(?:tinyasr|tinylid)_[a-z0-9_]+\b",symbols)}
    b.require(exports==b.EXPORTS,"C ABI export set differs")
    archive_sha=b.digest(archive)
    lib=work/"tinyasr-jni.dll"
    java=Path(os.environ["JAVA_HOME"])
    bridge=ROOT/"native-build/jni/bridge.c"
    b.require(b.digest(archive)==archive_sha,"archive changed")
    # cl uses the same installed MSVC/Windows SDK environment Rust uses.
    # Rust standard library requests native platform libraries via directives;
    # explicit known system import libraries also ensure older MSVC linkers.
    shared.run("cl","/nologo","/std:c11","/O2","/MD","/LD","/utf-8",
               "/I"+str(source/"include"),"/I"+str(java/"include"),"/I"+str(java/"include/win32"),
               str(bridge),str(archive),"/link","/OUT:"+str(lib),
               "ws2_32.lib","userenv.lib","bcrypt.lib","advapi32.lib","ntdll.lib","kernel32.lib",
               cwd=work)
    header=shared.run("dumpbin","/nologo","/headers",lib,capture=True)
    b.require("8664 machine (x64)" in header and "20B magic # (PE32+)" in header and re.search(r"\bDLL\s*$",header,re.M),"wrong PE x64 DLL")
    exp=shared.run("dumpbin","/nologo","/exports",lib,capture=True)
    actual=set(re.findall(r"^\s+\d+\s+[0-9A-Fa-f]+\s+[0-9A-Fa-f]+\s+(\w+)\s*$",exp,re.M))
    expected={"Java_top_aporia_tinyasr_internal_jni_JniBindings_"+x for x in shared.METHODS}
    b.require(actual==expected,"JNI export mismatch")
    deps=shared.run("dumpbin","/nologo","/dependents",lib,capture=True)
    needed={x.lower() for x in re.findall(r"^\s+([A-Za-z0-9_.\-]+\.dll)\s*$",deps,re.M|re.I)}
    expected_imports={"api-ms-win-core-synch-l1-2-0.dll","api-ms-win-crt-heap-l1-1-0.dll",
                      "api-ms-win-crt-math-l1-1-0.dll","api-ms-win-crt-runtime-l1-1-0.dll",
                      "api-ms-win-crt-string-l1-1-0.dll","kernel32.dll","ntdll.dll","vcruntime140.dll"}
    print("Windows PE import basenames", sorted(needed), flush=True)
    b.require(needed==expected_imports,"unexpected DLL dependency")
    provenance={"source":lock["source"]["commit"],"tree":lock["source"]["tree"],"target":TARGET,
                "rust":rustver,"cargo":cargover,"vcTools":os.environ.get("VCToolsVersion","unknown"),
                "windowsSdk":os.environ.get("WindowsSDKVersion","unknown"),"bridge":b.digest(bridge),
                "archive":archive_sha,"library":b.digest(lib),"needed":sorted(needed)}
    print("WINDOWS DEVELOPMENT PROVENANCE (unsigned, not attestation)",json.dumps(provenance,sort_keys=True),flush=True)
    return lib,archive_sha,b.key(provenance)


def main():
    b.require(platform.system()=="Windows" and platform.machine().lower() in ("amd64","x86_64"),"wrong Windows runner")
    work=Path(sys.argv[1]).resolve();work.mkdir(mode=0o700)
    env=ci.env_for(work,"windows-x64-jvm")
    # Kotlin's Windows wrapper delegates to BusyBox shell. JVM options are
    # later interpreted as shell words; use slash-form drive-absolute paths.
    home=work/"cache"/ci.job_key("windows-x64-jvm")/"home"
    env["KOTLIN_CLI_JAVA_OPTIONS"]=f"-Duser.home={home.as_posix()} -Dmaven.repo.local={(work/'maven').as_posix()}"
    ci.preflight("common-jvm",env)
    checkout=work/"source";ci.fetch_source(checkout)
    lib,digest,key=build_native(work,checkout)
    shared.stage(work,lib,digest,key,env,"x64","windows",COORD)
    # No real model acquisition in this package-only lane. The explicit
    # platform rejection occurs before any native/model admission.
    root=work/"unsupported-input"; root.mkdir()
    (root/"asr.placeholder").write_bytes(b"not a model")
    (root/"vad.placeholder").write_bytes(b"not a model")
    consumer=work/"consumer";app=consumer/"app";(app/"src").mkdir(parents=True)
    shared.copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    template=(ROOT/"spikes/alpha1-local-maven/jvm-consumer.module.yaml").read_text().replace("top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1",COORD)
    (app/"module.yaml").write_text(template)
    shutil.copy2(Path(__file__).with_name("Smoke.kt"),app/"src/Smoke.kt")
    env["TINYASR_PUBLIC_FIXTURES"]=str(root)
    for name in ("TINYASR_RUST_TOOLCHAIN_DIR","RUSTUP_HOME","CARGO_HOME"):
        env.pop(name,None)
    # Deliberately retain only actual JDK and Windows system discovery;
    # Toolchain wrapper has its own explicit bootstrap/shared cache.
    env["PATH"]=str(Path(env["JAVA_HOME"])/"bin")+";"+str(Path(os.environ["SystemRoot"])/"System32")+";"+os.environ["SystemRoot"]
    # The supplied runtime temp root must be an existing private standard
    # Windows directory; no permissive test ACL modification.
    try:
        output=shared.run(*shared.cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),cwd=consumer,env=env,capture=True)
    except subprocess.CalledProcessError as error:
        print((error.stdout or "")[-4000:],flush=True)
        raise
    print(output)
    b.require(output.count("PASS Windows x64 packaged SDK explicitly unsupported")==1,"runtime receipt missing")
    ci.summary("PASS Windows x64 DLL/private package and expected Unsupported; actual recognition NOT RUN / NOT PASSED. Unsigned development candidate, no release.")

if __name__=="__main__":main()
