#!/usr/bin/env python3
"""Offline iOS C ABI archive build/link-only.

Separate Apple mobile identity domain: do not mutate G2 builder or lock
bytes and invalidate existing Mac/Android attestations. Reuse shared
pinned source, Cargo isolation, digest and exclusive output helpers.
Never execute target code; no simulator/device operation.
"""
import argparse
import json
import os
import platform
import re
import shutil
import struct
import subprocess
import tempfile
import tomllib
from pathlib import Path

import build as b

ROOT = b.ROOT
LOCK = ROOT / "native-build/apple-mobile.lock.json"
ATTEST = ROOT / "native-build/apple-mobile-attestations.json"

def tools(args, mobile, host):
    b.require(platform.system()=="Darwin" and platform.machine()=="arm64", "unvalidated iOS build host")
    b.require(platform.mac_ver()[0] == mobile["host"]["os"] and
              b.run(["sw_vers","-buildVersion"],capture=True)==mobile["host"]["build"], "iOS host OS pin mismatch")
    b.require(b.run(["xcodebuild","-version"],capture=True) ==
              "Xcode "+mobile["xcode"].split(" (")[0]+"\nBuild version "+mobile["xcode"].split(" (")[1].rstrip(")"), "iOS Xcode pin mismatch")
    target = mobile["targets"][args.target]
    sdk_name = target["sdk"]
    def xcrun(*values): return b.run(["xcrun","--sdk",sdk_name,*values], capture=True)
    b.require(xcrun("--show-sdk-version")==mobile["sdk_version"] and
              xcrun("--show-sdk-build-version")==mobile["sdk_build"], "iOS SDK pin mismatch")
    sdk=Path(xcrun("--show-sdk-path")).resolve()
    clang=Path(xcrun("--find","clang")).resolve()
    nm=Path(xcrun("--find","nm")).resolve()
    ld=Path(xcrun("--find","ld")).resolve()
    rust, lexical, rv, cv=b.rust_toolchain(host)
    libs=rust/"lib/rustlib"/target["rust"]/"lib"
    b.require(any(libs.glob("libstd-*.rlib")), "missing pinned iOS Rust target; provision explicitly")
    core={"rustc":rv,"cargo":cv,"rust_binaries":{p:b.identity(rust/p) for p in ("bin/rustc","bin/cargo")},
          "rust_compiler_libraries":{p.name:b.identity(p) for p in sorted((rust/"lib").glob("*.dylib"))},
          "rust_target_libraries":b.tree_identity(libs)}
    # Scope: exact selected linker binaries, SDK receipt and directly used
    # stubs/runtime, NOT full SDK or platform SDK supply-chain attestation.
    resource=Path(b.run([clang,"--print-resource-dir"],capture=True))
    probe={"clang":b.run([clang,"--version"],capture=True).splitlines()[0],
           "tools":{p.name:b.identity(p) for p in (clang,nm,ld)},
           "sdk_settings":b.identity(sdk/"SDKSettings.json"),
           "link_deps":{p:b.identity(sdk/p) for p in ("usr/lib/libSystem.tbd",
               "System/Library/Frameworks/Security.framework/Security.tbd",
               "System/Library/Frameworks/CoreFoundation.framework/CoreFoundation.tbd")},
           "clang_runtime":b.identity(Path(b.run([clang,"-target",target["clang"],"-isysroot",sdk,
               "--print-libgcc-file-name"],capture=True))),
           "probe_headers":{"clang_stdint":b.identity(resource/"include/stdint.h"),
                            "sdk_stdint":b.identity(sdk/"usr/include/stdint.h")}}
    b.require(probe["clang"].startswith(host["host_validated"]["clang"].replace("clang ","clang version ")+" "), "Clang pin mismatch")
    return target,core,probe,rust,lexical,clang,nm,sdk

def object_platform(data, filetype):
    b.require(len(data)>=32 and data[:4]==b"\xcf\xfa\xed\xfe" and
              struct.unpack_from("<I",data,4)[0]==0x0100000C and
              struct.unpack_from("<I",data,12)[0]==filetype, "wrong arm64 Mach-O")
    count,size=struct.unpack_from("<II",data,16)
    end=32+size; offset=32; found=[]
    b.require(count<=4096 and end<=len(data), "invalid Mach-O commands")
    for _ in range(count):
        b.require(offset+8<=end,"truncated Mach-O command")
        cmd,length=struct.unpack_from("<II",data,offset)
        b.require(length>=8 and length%8==0 and offset+length<=end,"invalid Mach-O command range")
        if cmd==0x32: # LC_BUILD_VERSION
            b.require(length>=24,"truncated build version")
            found.append(struct.unpack_from("<II",data,offset+8))
        elif cmd in (0x24,0x25,0x2f,0x30): # legacy platform commands
            b.require(length>=16,"truncated legacy build version")
            found.append((-cmd,struct.unpack_from("<I",data,offset+8)[0]))
        offset+=length
    b.require(offset==end and len(found)==1,"missing or ambiguous Mach-O platform")
    return found[0]

def archive_members(path,target):
    data=path.read_bytes()
    b.require(data[:8]==b"!<arch>\n","invalid/thin archive")
    offset=8; members=0; explicit=0; own=0
    while offset<len(data):
        b.require(offset+60<=len(data) and data[offset+58:offset+60]==b"`\n","invalid archive header")
        name=data[offset:offset+16].decode("ascii").strip()
        size=int(data[offset+48:offset+58].decode("ascii").strip())
        start=offset+60; end=start+size
        b.require(size>=0 and end<=len(data),"invalid archive member range")
        if name.startswith("#1/"):
            length=int(name[3:]); b.require(0<length<=size,"invalid archive extended name")
            name=data[start:start+length].rstrip(b"\0").decode("utf-8")
            start+=length
        if name not in {"/","//","/SYM64/"} and not name.startswith("__.SYMDEF"):
            actual,minimum=object_platform(data[start:end],1)
            # Pinned device Rust std objects use legacy LC_VERSION_MIN_IPHONEOS;
            # simulator objects must have their distinct LC_BUILD_VERSION.
            b.require(actual==target["macho_platform"] or
                      (actual==-0x25 and target["macho_platform"]==2),"wrong iOS/archive platform")
            b.require(0<minimum<=0x000f0000,"archive minimum exceeds pinned iOS15 deployment")
            if actual==target["macho_platform"]: explicit+=1
            if name.startswith("tinyasr-"):
                b.require(actual==target["macho_platform"] and minimum==0x000f0000,"own crate platform/deployment differs")
                own+=1
            members+=1
        offset=end+size%2
    b.require(offset==len(data) and members>0 and explicit>0 and own>0,"empty/invalid archive")
    return {"members":members,"platform_tagged":explicit,"own_objects":own}

def exports(archive,nm):
    # Name/architecture checks here are independent of G2 target table.
    names=set()
    for line in b.run([nm,"--no-llvm-bc","-gU",archive],capture=True).splitlines():
        fields=line.split()
        if len(fields)>=3 and fields[-2].upper() in {"T","W"}:
            name=fields[-1].removeprefix("_")
            if name.startswith(("tinyasr_","tinylid_")): names.add(name)
    b.require(names==b.EXPORTS,"iOS C ABI export mismatch")
    return sorted(names)

def compile_archive(args,lock,mobile,target,rust,lexical,clang,sdk,work):
    source=work/"source"
    shutil.copytree(args.source,source)
    b.verify_source(source,lock); b.reject_ambient_cargo_config(source)
    flags=[f.format(source=source,work=work,rust_dir=rust,rust_lexical=lexical) for f in b.RUST_FLAGS]
    env=b.build_env(rust,work,flags)
    triple=target["rust"]
    env.update(SDKROOT=str(sdk),IPHONEOS_DEPLOYMENT_TARGET=mobile["deployment"])
    env[f"CARGO_TARGET_{triple.upper().replace('-','_')}_LINKER"]=str(clang)
    cargo=rust/"bin/cargo"
    metadata=json.loads(b.run([cargo,"metadata","--offline","--locked","--format-version","1"],cwd=source,env=env,capture=True))
    b.require(len(metadata["packages"])==1 and metadata["packages"][0]["source"] is None and metadata["packages"][0]["dependencies"]==[],"unexpected Cargo graph")
    b.run([cargo,*b.CARGO_ARGS,"--target",triple],cwd=source,env=env)
    archive=work/"target"/triple/"release/libtinyasr.a"
    data=archive.read_bytes()
    for p in {str(rust),str(lexical),str(work),str(source)}:
        b.require(os.fsencode(p) not in data,"private build path embedded in iOS archive")
    return archive,source,env

def link(archive,target,clang,sdk,headers,work,env):
    source=work/"abi.c"; source.write_text('#include "tinyasr.h"\nint main(void){return tinyasr_version()==10?0:1;}\n')
    output=work/"abi-link-only"
    b.run([clang,"-target",target["clang"],"-isysroot",sdk,"-I",headers,source,
           "-Xlinker","-force_load","-Xlinker",archive,"-framework","Security","-framework","CoreFoundation","-o",output],env=env)
    b.require(object_platform(output.read_bytes(),2)==(target["macho_platform"],0x000f0000),"wrong linked iOS platform")
    return {"macho_platform":target["macho_platform"],"abi_runtime":None}

def expected(inputs):
    doc=b.load(ATTEST)
    b.require(set(doc)=={"schema","archives"} and type(doc["schema"]) is int and doc["schema"]==1 and isinstance(doc["archives"],dict),"invalid iOS attestation schema")
    for k,record in doc["archives"].items():
        b.require(re.fullmatch("[0-9a-f]{64}",k) and set(record)=={"target","archive"} and record["target"] in ("ios-arm64","ios-simulator-arm64"),"invalid iOS attestation entry")
        a=record["archive"]
        b.require(set(a)=={"size","sha256"} and type(a["size"]) is int and a["size"]>0 and re.fullmatch("[0-9a-f]{64}",a["sha256"]),"invalid iOS archive identity")
    record=doc["archives"].get(b.key(inputs))
    if record is None: return None
    b.require(record["target"]==inputs["target"],"iOS attestation target mismatch")
    return record["archive"]

def inspect(out,inputs,target,nm,trusted,probe,final=None):
    files={"libtinyasr.a","include/tinyasr.h","include/tinylid.h","LICENSE","tinyasr.def"}
    b.require(b.exact_files(out)==files|{"manifest.json"},"wrong iOS artifact file set")
    manifest=b.load(out/"manifest.json")
    b.require(set(manifest)=={"input_key","inputs","files","members","exports","link_probe","probe_identity"} and
              manifest["inputs"]==inputs and manifest["input_key"]==b.key(inputs) and manifest["probe_identity"]==probe,"stale/wrong iOS artifact")
    b.require(manifest["files"]=={p:b.identity(out/p) for p in sorted(files)},"damaged iOS artifact")
    b.require_archive_identity(out/"libtinyasr.a",trusted) # before nm/link
    b.require(manifest["members"]==archive_members(out/"libtinyasr.a",target) and
              manifest["exports"]==exports(out/"libtinyasr.a",nm),"iOS member/export mismatch")
    for f in ("include/tinyasr.h","include/tinylid.h","LICENSE"):
        b.require(manifest["files"][f]==inputs["source_files"][f],"wrong locked header/license")
    b.require((out/"tinyasr.def").read_text()==b.definition(final or out),"wrong iOS definition")
    b.require(manifest["link_probe"]=={"macho_platform":target["macho_platform"],"abi_runtime":None},"wrong link-only receipt")
    return manifest

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream-lock",type=Path,default=ROOT/"upstream.lock")
    p.add_argument("--toolchain-lock",type=Path,default=ROOT/"toolchain.lock.json")
    p.add_argument("--rust-toolchain",type=Path,default=ROOT/"rust-toolchain.toml")
    sub=p.add_subparsers(dest="command",required=True)
    build=sub.add_parser("build")
    build.add_argument("--source",type=Path,default=ROOT/".native-input/source")
    build.add_argument("--target",choices=("ios-arm64","ios-simulator-arm64"),required=True)
    build.add_argument("--output",type=Path,required=True);build.add_argument("--verify-only",action="store_true")
    args=p.parse_args()
    try:
        lock=b.load(args.upstream_lock); host=b.load(args.toolchain_lock); mobile=b.load(LOCK)
        b.require(platform.python_version()==host["host_validated"]["python"],"Python pin mismatch")
        b.require(tomllib.loads(args.rust_toolchain.read_text()).get("toolchain")=={"channel":host["rust_toolchain"],"profile":"minimal"},"Rust lock pin mismatch")
        b.require(mobile["schema"]==1 and mobile["deployment"]=="15.0","unsupported iOS lock")
        b.verify_source(args.source,lock)
        target,core,probe,rust,lexical,clang,nm,sdk=tools(args,mobile,host)
        inputs={"schema":1,"target":args.target,"target_config":target,"abi":b.ABI,
                "source_files":b.source_manifest(lock),"upstream_lock":b.identity(args.upstream_lock),
                "host_lock":b.identity(args.toolchain_lock),"rust_toolchain":b.identity(args.rust_toolchain),
                "mobile_lock":b.identity(LOCK),"builder":b.identity(Path(__file__)),"base_builder":b.identity(Path(b.__file__)),
                "cargo_flags":b.CARGO_ARGS,"rust_flags":b.RUST_FLAGS,"tool_identity":core,"sdk_probe_identity":probe}
        trusted=expected(inputs)
        requested=args.output.absolute()
        b.require(not requested.is_symlink(),"iOS output may not be symlink")
        out=requested.parent.resolve()/requested.name
        if out.exists():
            b.require(not args.verify_only or trusted is not None,"unattested iOS key; strict verify-only requires reviewed archive")
            with tempfile.TemporaryDirectory(prefix="ios-verify-",dir="/tmp") as t:
                work=Path(t).resolve()
                if trusted is None:
                    original,_,_=compile_archive(args,lock,mobile,target,rust,lexical,clang,sdk,work)
                    trusted=b.identity(original)
                m=inspect(out,inputs,target,nm,trusted,probe)
                b.require(link(out/"libtinyasr.a",target,clang,sdk,out/"include",work,b.build_env(rust,work,[]))==m["link_probe"],"iOS cached link mismatch")
        else:
            b.require(not args.verify_only,"iOS output absent")
            out.parent.mkdir(parents=True,exist_ok=True)
            with tempfile.TemporaryDirectory(prefix="ios-build-",dir="/tmp") as t, tempfile.TemporaryDirectory(prefix="ios-install-",dir=out.parent) as temp:
                work=Path(t).resolve(); stage=Path(temp)/"output"; stage.mkdir(); (stage/"include").mkdir()
                original,source,env=compile_archive(args,lock,mobile,target,rust,lexical,clang,sdk,work)
                archive=stage/"libtinyasr.a"; shutil.copyfile(original,archive)
                if trusted is None: trusted=b.identity(original)
                b.require_archive_identity(archive,trusted)
                for f in ("include/tinyasr.h","include/tinylid.h","LICENSE"): shutil.copyfile(source/f,stage/f)
                members=archive_members(archive,target); symbols=exports(archive,nm)
                linked=link(archive,target,clang,sdk,stage/"include",work,env)
                (stage/"tinyasr.def").write_text(b.definition(out))
                manifest={"input_key":b.key(inputs),"inputs":inputs,"files":{f:b.identity(stage/f) for f in sorted(b.exact_files(stage))},
                          "members":members,"exports":symbols,"link_probe":linked,"probe_identity":probe}
                (stage/"manifest.json").write_bytes(b.encoded(manifest))
                inspect(stage,inputs,target,nm,trusted,probe,final=out)
                b.rename_exclusive(stage,out)
        print(f"iOS link-only {args.target}: key={b.key(inputs)} archive={b.identity(out/'libtinyasr.a')}")
    except (ValueError,OSError,KeyError,TypeError,subprocess.CalledProcessError) as e:
        print(f"iOS build FAIL: {e}")
        return 1
    return 0
if __name__=="__main__": raise SystemExit(main())
