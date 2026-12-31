#!/usr/bin/env python3
"""Build the pinned upstream web/wasm crate offline (single-thread SIMD128).

Separate Wasm identity domain. Upstream prebuilt bytes are never copied
into production build outputs. Unknown fresh build/rebuild may be
validated locally; strict verify-only needs an independently reviewed
artifact digest.
"""
import argparse
import json
import os
import platform
import re
import shutil
import subprocess
import tempfile
import tomllib
from pathlib import Path
import build as b

ROOT=b.ROOT
TARGET="wasm32-unknown-unknown"
LOCK=ROOT/"native-build/wasm.lock.json"
ATTEST=ROOT/"native-build/wasm-attestations.json"
CHECK=ROOT/"spikes/g5-01-wasm/check-node.mjs"
ABI_CHECK=ROOT/"spikes/g5-01-wasm/abi.js"
WEB_FILES=("web/wasm/Cargo.toml","web/wasm/src/lib.rs")
ARGS=["build","--offline","--locked","--release","--target",TARGET]
FLAGS=b.RUST_FLAGS+["-Ctarget-feature=+simd128"]

def source_files(lock):
    result=b.source_manifest(lock)
    result.update({p:lock["source"]["source_files"][p] for p in WEB_FILES})
    result["web/wasm/Cargo.lock"]=lock["source"]["cargo_resolution"]["web_wasm"]["generated_lock"]
    return result

def verify_source(path,lock):
    expected=source_files(lock)
    b.require(b.exact_files(path)==set(expected),"wrong Wasm prepared source file set")
    for p,ident in expected.items(): b.require(b.identity(path/p)==ident,"wrong locked Wasm source: "+p)

def prepare(args,lock,host):
    out=args.output.absolute()
    b.require(not out.exists() and not out.is_symlink(),"Wasm prepare output exists")
    out.parent.mkdir(parents=True,exist_ok=True)
    rust,_,_,_=b.rust_toolchain(host)
    with tempfile.TemporaryDirectory(prefix="wasm-prepare-",dir=out.parent) as tmp:
        work=Path(tmp).resolve(); stage=work/"source"
        b.prepare(args.source,stage,lock,rust)
        for p in WEB_FILES:
            (stage/p).parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(args.source/p,stage/p)
            b.require(b.identity(stage/p)==source_files(lock)[p],"wrong locked web source")
        supplied=args.source/"web/wasm/Cargo.lock"
        dest=stage/"web/wasm/Cargo.lock"
        if supplied.is_file(): shutil.copyfile(supplied,dest)
        else:
            b.reject_ambient_cargo_config(stage/"web/wasm")
            b.run([rust/"bin/cargo","generate-lockfile","--offline"],cwd=stage/"web/wasm",env=b.build_env(rust,work,[]))
        verify_source(stage,lock)
        b.rename_exclusive(stage,out)
    print("Prepared locked web crate (no upstream .wasm or model assets)")

def tools(host,wasm):
    b.require(platform.mac_ver()[0]==host["host_validated"]["os"].removeprefix("macOS ") and
              b.run(["sw_vers","-buildVersion"],capture=True)==wasm["host_build"],"Wasm host pin mismatch")
    rust,lexical,rv,cv=b.rust_toolchain(host)
    libs=rust/"lib/rustlib"/TARGET/"lib"
    b.require(any(libs.glob("libstd-*.rlib")),"missing pinned Rust wasm32-unknown-unknown target; provision explicitly")
    toolbin=rust/"lib/rustlib/aarch64-apple-darwin/bin"
    node=Path(shutil.which("node") or "").resolve()
    b.require(node.is_file() and b.run([node,"--version"],capture=True)=="v"+host["host_validated"]["node"],"Node pin mismatch")
    core={"rustc":rv,"cargo":cv,"rust_binaries":{p:b.identity(rust/p) for p in ("bin/rustc","bin/cargo")},
          "rust_compiler_libraries":{p.name:b.identity(p) for p in sorted((rust/"lib").glob("*.dylib"))},
          "rust_target_libraries":b.tree_identity(libs),"rust_lld":b.identity(toolbin/"rust-lld")}
    probe={"node":b.identity(node),"objdump":b.identity(toolbin/"llvm-objdump")}
    return rust,lexical,core,probe,node,toolbin/"llvm-objdump"

def compile_wasm(args,lock,rust,lexical,work):
    source=work/"source"
    shutil.copytree(args.source,source);verify_source(source,lock)
    crate=source/"web/wasm";b.reject_ambient_cargo_config(crate)
    flags=[f.format(source=source,work=work,rust_dir=rust,rust_lexical=lexical) for f in FLAGS]
    env=b.build_env(rust,work,flags)
    # Cargo 1.98 stable does not support the upstream script's unstable
    # trim-paths profile setting. Retain explicit Rust remaps and the
    # embedded-path check below, without nightly or a new toolchain.
    cargo=rust/"bin/cargo"
    metadata=json.loads(b.run([cargo,"metadata","--offline","--locked","--format-version","1"],cwd=crate,env=env,capture=True))
    actual=sorted((p["name"],p["version"],sorted(d["name"] for d in p["dependencies"])) for p in metadata["packages"])
    expected=sorted((p["name"],p["version"],sorted(p["dependency_names"])) for p in lock["source"]["cargo_resolution"]["web_wasm"]["packages"])
    b.require(actual==expected and all(p["source"] is None for p in metadata["packages"]),"unexpected web Cargo graph")
    b.run([cargo,*ARGS],cwd=crate,env=env)
    path=work/"target"/TARGET/"release/tinyasr_web.wasm"
    payload=path.read_bytes()
    for p in {str(rust),str(lexical),str(work),str(source)}:b.require(os.fsencode(p) not in payload,"local path embedded in Wasm")
    return path

def check_disassembly(text):
    # LLVM Wasm -d instruction rows are address, hex opcode bytes, mnemonic;
    # ignore function/symbol names, operands and local declarations.
    mnemonics = re.findall(
        r"^[ \t]*[0-9a-f]+:[ \t]+(?:[0-9a-f]{2}[ \t]+)+([a-z][a-z0-9_.]*)\b",
        text, re.M,
    )
    for mnemonic in mnemonics:
        parts = mnemonic.split(".")
        b.require("atomic" not in parts and not any(
            part == "relaxed" or part.startswith("relaxed_") for part in parts
        ), "forbidden Wasm atomic/relaxed SIMD instruction: "+mnemonic)
    b.require(any(m.split(".")[0] in {"v128","i8x16","i16x8","i32x4","i64x2","f32x4","f64x2"}
                  for m in mnemonics), "missing SIMD128 opcode")

def validate(path,node,objdump):
    b.require(path.is_file() and not path.is_symlink() and 8<=path.stat().st_size<=8*1024*1024,"invalid bounded Wasm artifact")
    b.require(path.read_bytes()[:8]==b"\0asm\x01\0\0\0","invalid Wasm binary")
    text=b.run([objdump,"-d",path],capture=True)
    check_disassembly(text)
    receipt=json.loads(b.run([node,CHECK,path],capture=True),object_pairs_hook=b.unique_object)
    b.require(receipt["abi"]==b.ABI and receipt["memory"]=="unshared","invalid Node ABI receipt")
    return receipt

def trusted(inputs):
    doc=b.load(ATTEST)
    b.require(set(doc)=={"schema","artifacts"} and type(doc["schema"]) is int and doc["schema"]==1 and isinstance(doc["artifacts"],dict),"invalid Wasm attestation schema")
    for k,v in doc["artifacts"].items():
        b.require(re.fullmatch("[0-9a-f]{64}",k) and isinstance(v,dict) and set(v)=={"size","sha256"} and type(v["size"]) is int and v["size"]>0 and re.fullmatch("[0-9a-f]{64}",v["sha256"]),"invalid Wasm attestation identity")
    return doc["artifacts"].get(b.key(inputs))

def inspect(out,inputs,expected,node,objdump):
    b.require(b.exact_files(out)=={"tinyasr.wasm","manifest.json"},"wrong Wasm output files")
    manifest=b.load(out/"manifest.json")
    b.require(set(manifest)=={"input_key","inputs","artifact","abi_check"} and manifest["input_key"]==b.key(inputs) and manifest["inputs"]==inputs,"stale/wrong Wasm manifest")
    actual=b.identity(out/"tinyasr.wasm")
    b.require(actual==expected==manifest["artifact"],"Wasm artifact differs from reviewed/rebuilt bytes")
    b.require(validate(out/"tinyasr.wasm",node,objdump)==manifest["abi_check"],"Wasm ABI receipt differs")

def build(args,lock,host,wasm):
    verify_source(args.source,lock)
    rust,lexical,core,probe,node,objdump=tools(host,wasm)
    inputs={"schema":1,"target":TARGET,"abi":b.ABI,"source_files":source_files(lock),
            "upstream_lock":b.identity(args.upstream_lock),"toolchain_lock":b.identity(args.toolchain_lock),
            "rust_toolchain":b.identity(args.rust_toolchain),"wasm_lock":b.identity(LOCK),
            "builder":b.identity(Path(__file__)),"base_builder":b.identity(Path(b.__file__)),
            "abi_checks":{p.name:b.identity(p) for p in (CHECK,ABI_CHECK)},
            "cargo_flags":ARGS,"rust_flags":FLAGS,"trim_paths":"explicit-rust-remaps","tool_identity":core,"probe_identity":probe}
    expected=trusted(inputs)
    requested=args.output.absolute()
    b.require(not requested.is_symlink(),"Wasm output may not be symlink")
    out=requested.parent.resolve()/requested.name
    if out.exists():
        b.require(not args.verify_only or expected is not None,"unattested Wasm key; strict verify-only requires reviewed bytes")
        if expected is None:
            with tempfile.TemporaryDirectory(prefix="wasm-rebuild-",dir="/tmp") as tmp:
                expected=b.identity(compile_wasm(args,lock,rust,lexical,Path(tmp).resolve()))
        inspect(out,inputs,expected,node,objdump)
    else:
        b.require(not args.verify_only,"Wasm output absent")
        out.parent.mkdir(parents=True,exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="wasm-build-",dir="/tmp") as tmp,tempfile.TemporaryDirectory(prefix="wasm-install-",dir=out.parent) as final:
            original=compile_wasm(args,lock,rust,lexical,Path(tmp).resolve())
            stage=Path(final)/"output";stage.mkdir();artifact=stage/"tinyasr.wasm";shutil.copyfile(original,artifact)
            if expected is None:expected=b.identity(original)
            b.require(b.identity(artifact)==expected,"Wasm bytes differ from reviewed/rebuilt artifact")
            receipt=validate(artifact,node,objdump)
            (stage/"manifest.json").write_bytes(b.encoded({"input_key":b.key(inputs),"inputs":inputs,"artifact":expected,"abi_check":receipt}))
            inspect(stage,inputs,expected,node,objdump);b.rename_exclusive(stage,out)
    print("Wasm validated (Node only; browser separate)",b.key(inputs),b.identity(out/"tinyasr.wasm"))

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream-lock",type=Path,default=ROOT/"upstream.lock")
    p.add_argument("--toolchain-lock",type=Path,default=ROOT/"toolchain.lock.json")
    p.add_argument("--rust-toolchain",type=Path,default=ROOT/"rust-toolchain.toml")
    sub=p.add_subparsers(dest="command",required=True)
    prep=sub.add_parser("prepare");prep.add_argument("--source",type=Path,required=True);prep.add_argument("--output",type=Path,default=ROOT/".wasm-input/source")
    task=sub.add_parser("build");task.add_argument("--source",type=Path,default=ROOT/".wasm-input/source");task.add_argument("--output",type=Path,required=True);task.add_argument("--verify-only",action="store_true")
    args=p.parse_args()
    try:
        lock=b.load(args.upstream_lock);host=b.load(args.toolchain_lock);wasm=b.load(LOCK)
        b.require(platform.system()=="Darwin" and platform.machine()=="arm64" and platform.python_version()==host["host_validated"]["python"],"unvalidated Wasm build host")
        b.require(tomllib.loads(args.rust_toolchain.read_text()).get("toolchain")=={"channel":host["rust_toolchain"],"profile":"minimal"},"Rust lock mismatch")
        b.require(wasm["schema"]==1 and wasm["target"]==TARGET and wasm["feature"]=="+simd128","unsupported Wasm lock")
        if args.command=="prepare":prepare(args,lock,host)
        else:build(args,lock,host,wasm)
    except (ValueError,OSError,KeyError,TypeError,subprocess.CalledProcessError) as e:
        print("Wasm build FAIL:",e);return 1
    return 0
if __name__=="__main__":raise SystemExit(main())
