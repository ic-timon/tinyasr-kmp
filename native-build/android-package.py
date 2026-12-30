#!/usr/bin/env python3
"""Android JNI resources and unsigned AAR/local stage (not publication)."""
import argparse
import hashlib
import io
import json
import os
import re
import stat
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path, PurePosixPath
import build as b

ROOT = Path(__file__).resolve().parents[1]
ABIS = {"arm64-v8a": ("android-arm64-v8a", 183), "x86_64": ("android-x86_64", 62)}
NATIVE = {f"jni/{abi}/libtinyasr-jni.so": abi for abi in ABIS}
NESTED = "libs/tinyasr-kmp-jvm.jar"
AAR_INPUT = {"AndroidManifest.xml", NESTED}
MODULE = "tinyasr-kmp"
SUFFIXES = {
    MODULE: (".jar", "-kotlin-tooling-metadata.json"),
    MODULE+"-android": (".aar", "-javadoc.jar"),
    MODULE+"-jvm": (".jar", "-javadoc.jar"),
    MODULE+"-macosarm64": (".klib", "-javadoc.jar", "-cinterop-tinyasr.klib"),
    MODULE+"-wasm-js": (".klib", "-javadoc.jar"),
}
ALG = ("md5", "sha1", "sha256", "sha512")
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
require = b.require


def sha(data, algorithm="sha256"):
    return hashlib.new(algorithm, data).hexdigest()


def unique(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"duplicate JSON key: {key}")
        result[key] = value
    return result


def signed(name):
    upper = name.upper()
    return upper.endswith((".ASC", ".SIG", ".SF", ".DSA", ".RSA", ".EC")) or upper.startswith("META-INF/SIG-")


def read_zip(data):
    """G0 strict reader adapted for bounded production payloads."""
    entries, seen, total = {}, set(), 0
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        require(len(archive.infolist()) <= 10000, "too many ZIP entries")
        for item in archive.infolist():
            require(item.orig_filename == item.filename, "ZIP filename truncation")
            name = item.filename.removesuffix("/")
            require(name and not name.startswith("/") and "\\" not in name and
                    not any(ord(c) < 32 for c in name) and not re.match(r"^[A-Za-z]:", name) and
                    all(p not in ("", ".", "..") for p in name.split("/")), "unsafe ZIP entry")
            require(name.casefold() not in seen, "duplicate/ambiguous ZIP entry")
            seen.add(name.casefold())
            require(not item.flag_bits & 1 and not signed(name), "encrypted or signed ZIP")
            require(stat.S_IFMT(item.external_attr >> 16) in (0, stat.S_IFDIR if item.is_dir() else stat.S_IFREG),
                    "non-regular ZIP entry")
            total += item.file_size
            require(item.file_size <= 32*1024*1024 and total <= 128*1024*1024, "ZIP size budget")
            if not item.is_dir():
                entries[name] = archive.read(item)
        folded = {p.casefold() for p in entries}
        require(not any(str(parent).casefold() in folded for p in entries for parent in PurePosixPath(p).parents),
                "ZIP file/directory collision")
        manifest = next((v for p,v in entries.items() if p.casefold()=="meta-inf/manifest.mf"),b"").lower()
        require(b"-digest:" not in manifest and b"-digest-" not in manifest, "signed JAR manifest")
    return entries


def zip_bytes(entries):
    result = io.BytesIO()
    with zipfile.ZipFile(result, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, data in sorted(entries.items()):
            item = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            item.create_system = 3
            item.external_attr = 0o100644 << 16
            archive.writestr(item, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    return result.getvalue()


def elf(data, abi):
    require(len(data) >= 64 and data[:7] == b"\x7fELF\x02\x01\x01", "expected ELF64 LE")
    require(struct.unpack_from("<HH", data, 16) == (3, ABIS[abi][1]), "wrong ELF architecture/type")
    offset = struct.unpack_from("<Q", data, 32)[0]
    entsize, count = struct.unpack_from("<HH", data, 54)
    require(entsize == 56 and count and offset >= 64 and offset + entsize*count <= len(data), "bad ELF program header")
    alignments = []
    for i in range(count):
        at = offset + i*entsize
        if struct.unpack_from("<I", data, at)[0] == 1:
            off, vaddr = struct.unpack_from("<QQ", data, at+8)
            filesz, memsz, alignment = struct.unpack_from("<QQQ", data, at+32)
            require(filesz <= memsz and off+filesz <= len(data), "ELF segment bounds")
            require(alignment >= 16384 and alignment & (alignment-1) == 0 and off%alignment == vaddr%alignment,
                    "ELF PT_LOAD not 16 KiB aligned")
            alignments.append(alignment)
    require(alignments, "missing PT_LOAD")
    return alignments


def link_resources(arm, x64, output):
    output = output.absolute()
    require(not output.is_symlink(), "resource output symlink")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="android-link-", dir=output.parent) as td:
        stage = Path(td)/"resources"
        for abi, archive in (("arm64-v8a", arm), ("x86_64", x64)):
            name = stage / f"jni/{abi}/libtinyasr-jni.so"
            b.run([sys.executable, ROOT/"native-build/jni-link.py", "--target", ABIS[abi][0], "--archive-dir", archive, "--output", name])
            elf(name.read_bytes(), abi)
        if output.exists():
            require(output.is_dir() and not any(p.is_symlink() for p in output.rglob("*")), "unsafe resource output")
            require({p.relative_to(output) for p in output.rglob("*")} == {p.relative_to(stage) for p in stage.rglob("*")}
                    and all((output/p).is_file() and b.digest(output/p) == b.digest(stage/p)
                            for p in map(Path, NATIVE)), "stale/damaged Android resources")
        else:
            b.rename_exclusive(stage, output)


def verify_links(build_dir, workspace):
    tasks = build_dir/"tasks"
    generated = tasks/"_tinyasr-kmp_packageAndroid@tinyasr-build/resources"
    # Recreate independently from the attested archive, not a mutable resource
    # manifest. Byte equality ties the AAR to this trusted producer build.
    expected = workspace/"verified"
    link_resources(tasks/"_tinyasr-kmp_nativeAndroidArm64@tinyasr-build/native",
                   tasks/"_tinyasr-kmp_nativeAndroidX64@tinyasr-build/native", expected)
    require(generated.is_dir() and not generated.is_symlink() and not any(p.is_symlink() for p in generated.rglob("*")),
            "missing or unsafe generated resources")
    require({p.relative_to(generated) for p in generated.rglob("*")} == {p.relative_to(expected) for p in expected.rglob("*")},
            "unexpected generated resources")
    native = {p: (expected/p).read_bytes() for p in NATIVE}
    require(all((generated/p).is_file() and (generated/p).read_bytes() == data for p, data in native.items()),
            "generated resource differs from attested link")
    return native


def manifest(data):
    m = ET.fromstring(data)
    require(m.tag == "manifest" and m.get("package") == "io.github.ictimon.tinyasr", "wrong AAR manifest package")
    sdk = m.findall("uses-sdk")
    require(len(sdk)==1 and sdk[0].get("{http://schemas.android.com/apk/res/android}minSdkVersion")=="23", "wrong minSdk")
    require(not m.findall("uses-permission"), "unexpected library permission")


def relocate(source, native):
    entries = read_zip(source)
    require(set(entries) == AAR_INPUT, "wrong raw target AAR entries")
    manifest(entries["AndroidManifest.xml"])
    jar = read_zip(entries[NESTED])
    paths = {p for p in jar if p.startswith("jni/") or p.endswith(".so")}
    require(paths == set(NATIVE) == set(native), "wrong native payload set")
    for p in paths:
        require(jar[p] == native[p], "native source digest mismatch")
        elf(jar[p], NATIVE[p])
        entries[p] = jar.pop(p)
    require("tinyasr/internal/jni/JniBindings.class" in jar and "tinyasr/internal/jni/AndroidRuntime.class" in jar, "wrong Android classes")
    nonclasses = {p for p in jar if not p.endswith(".class")}
    require(len(nonclasses)==2 and "META-INF/MANIFEST.MF" in nonclasses and
            any(re.fullmatch(r"META-INF/(?:[A-Za-z0-9_.]+_)?tinyasr-kmp\.kotlin_module",p) for p in nonclasses),
            "unexpected Android code JAR resource")
    require(all(v.startswith(b"\xca\xfe\xba\xbe") for p,v in jar.items() if p.endswith(".class")), "invalid Android class payload")
    require(not any(p.endswith((".so", ".dylib", ".a", ".tzf", ".onnx", ".bin", ".tpar", ".kt", ".java"))
                    or "JniTestBindings" in p or p.startswith("tinyasr/runtime/") for p in jar), "foreign resource")
    entries[NESTED] = zip_bytes(jar)
    # Standard AAR consumer-rule entry; narrow bridge names only. No
    # broad keep, warning suppression, or claimed R8/minified runtime.
    entries["proguard.txt"] = (ROOT/"native-build/android-consumer.pro").read_bytes()
    return zip_bytes(entries)


def coordinate(group, version, module):
    return {"group": group, "module": module, "version": version}


def url(version, module):
    return f"../../{module}/{version}/{module}-{version}.module"


def attributes(platform, usage, env, **extra):
    return {"org.gradle.category": "library", "org.gradle.jvm.environment": env,
            "org.gradle.usage": usage, "org.jetbrains.kotlin.platform.type": platform, **extra}


def dependency(group, module, version):
    return {"group": group, "module": module, "version": {"requires": version}}


def graph(group, version):
    # Independently specified Toolchain 0.15 graph, including both API and
    # runtime redirects and actual pinned runtime dependencies.
    deps = [dependency("org.jetbrains.kotlinx", "kotlinx-serialization-json", "1.11.0"),
            dependency("org.jetbrains.kotlinx", "kotlinx-coroutines-core", "1.10.2"),
            dependency("org.jetbrains.kotlin", "kotlin-stdlib", "2.5.0")]
    android_deps = deps + [dependency("org.jetbrains.kotlin", f"kotlin-stdlib-jdk{x}", "2.5.0") for x in (7,8)]
    def file(name, module, suffix):
        return {"name": f"{name}-{version}{suffix}", "url": f"{module}-{version}{suffix}"}
    def variant(name, attrs, files, dependencies=()):
        result = {"name": name, "attributes": attrs, "files": files}
        if dependencies: result["dependencies"] = dependencies
        return result
    contracts = {MODULE: [variant("metadataApiElements", attributes("common", "kotlin-metadata", "non-jvm"),
                                  [file(MODULE+"-metadata", MODULE, ".jar")])]}
    for suffix, platform, env, ext, runtime in (("android","androidJvm","android",".aar",android_deps),
                                                  ("jvm","jvm","standard-jvm",".jar",deps)):
        module = MODULE+"-"+suffix
        contracts[module] = [variant(f"{suffix}{kind}Elements-published",
             attributes(platform, "java-"+kind.lower(), env, **{"org.gradle.libraryelements": ext[1:]}),
             [file(MODULE+"-"+suffix+"Main",module,ext)], runtime if kind=="Runtime" else ())
             for kind in ("Api","Runtime")]
    module = MODULE+"-macosarm64"
    contracts[module] = [variant("macosArm64ApiElements-published",
        attributes("native","kotlin-api","non-jvm",**{"artifactType":"org.jetbrains.kotlin.klib","org.jetbrains.kotlin.native.target":"macos_arm64"}),
        [file(MODULE+"-macosArm64Main",module,".klib"),
         {"name":f"{MODULE}-macosArm64Cinterop-tinyasrMain-{version}.klib","url":f"{module}-{version}-cinterop-tinyasr.klib"}], deps)]
    module = MODULE+"-wasm-js"
    contracts[module] = [variant(f"wasmJs{kind}Elements-published",
        attributes("wasm","kotlin-"+kind.lower(),"non-jvm",**{"org.jetbrains.kotlin.wasm.target":"js"}),
        [file(MODULE+"-wasmJsMain",module,".klib")], deps if kind=="Runtime" else ()) for kind in ("Api","Runtime")]
    for module, variants in list(contracts.items()):
        if module != MODULE:
            for v in variants:
                contracts[MODULE].append({"name":v["name"],"attributes":v["attributes"],
                    "available-at":{"url":url(version,module),**coordinate(group,version,module)}})
    return {m:{v["name"]:v for v in variants} for m,variants in contracts.items()}


def regular(path):
    require(path.is_file() and not path.is_symlink(), "non-regular publication member")
    require(path.stat().st_size <= 128*1024*1024, "publication member exceeds size budget")
    return path.read_bytes()


def read_publication(repo, group, version):
    require(re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+",group) and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9.-]{0,63}",version)
            and version not in (".",".."), "invalid coordinate")
    group_path = repo
    require(group_path.is_dir() and not group_path.is_symlink(), "unsafe publication root")
    for piece in group.split("."):
        group_path = group_path/piece
        require(group_path.is_dir() and not group_path.is_symlink(), "missing or symlinked publication group")
    require({p.name for p in group_path.iterdir()} == set(SUFFIXES), "foreign/omitted module")
    all_files = {}
    for module,suffixes in SUFFIXES.items():
        parent = group_path/module
        directory = parent/version
        require(parent.is_dir() and not parent.is_symlink() and directory.is_dir() and not directory.is_symlink(), "missing coordinate")
        require({p.name for p in parent.iterdir()} <= {version,"maven-metadata-local.xml"}, "foreign module version")
        if (parent/"maven-metadata-local.xml").exists(): regular(parent/"maven-metadata-local.xml")
        names = {f"{module}-{version}{x}" for x in (".module",".pom",*suffixes)}
        files = {}
        for p in directory.iterdir():
            data = regular(p)
            if p.name == "_remote.repositories": continue
            require(not signed(p.name), "signed publication input")
            if p.suffix[1:] in ALG:
                target = p.with_suffix("")
                require(target.name in names and data.decode("ascii").strip()==sha(regular(target),p.suffix[1:]), "input checksum mismatch")
                continue
            require(p.name in names,"unexpected publication member")
            files[p.name] = data
        require(set(files)==names,"incomplete coordinate")
        all_files[module] = files
    return all_files


def pom_text(element, tag, default=None):
    fields=element.findall("m:"+tag,NS)
    require(len(fields)<=1,"duplicate POM field")
    return fields[0].text if fields else default


def verify_graph(files, group, version):
    expected = graph(group,version)
    for module,variants in expected.items():
        members=files[module]; stem=f"{module}-{version}"
        data=json.loads(members[stem+".module"],object_pairs_hook=unique)
        component=coordinate(group,version,MODULE)
        if module!=MODULE: component["url"]=url(version,MODULE)
        component["attributes"]={"org.gradle.status":"release"}
        require(set(data)=={"formatVersion","component","createdBy","variants"} and data["formatVersion"]=="1.1"
                and data["component"]==component and data["createdBy"]=={"kotlinToolchain":{"version":"0.15.0"}}, "metadata component/format mismatch")
        actual=data["variants"]
        names=[v["name"] for v in actual]
        require(len(names)==len(set(names)) and set(names)==set(variants),"missing/duplicate variant")
        for v in actual:
            want=variants[v["name"]]
            if "available-at" in want:
                require(v==want,"bad redirect")
                continue
            require(set(v)==set(want) and v["attributes"]==want["attributes"] and v.get("dependencies")==want.get("dependencies"),"wrong variant semantics")
            refs=v["files"]
            require(len(refs)==len(want["files"]),"wrong file reference count")
            actual_refs=[]
            for record in refs:
                require({"name","url","size","sha1","md5"} <= set(record) <= {"name","url","size",*ALG},"wrong file reference schema")
                actual_refs.append({"name":record["name"],"url":record["url"]})
                payload=members[record["url"]]
                require(type(record["size"]) is int and record["size"]==len(payload) and
                        all(record[a]==sha(payload,a) for a in ALG if a in record),"metadata payload size/digest mismatch")
            require(sorted(actual_refs,key=lambda r:r["url"])==sorted(want["files"],key=lambda r:r["url"]),"wrong leaf file refs")
        pom=ET.fromstring(members[stem+".pom"])
        packaging = "pom" if module==MODULE else "aar" if module.endswith("-android") else "jar" if module.endswith("-jvm") else "klib"
        for tag,value in (("groupId",group),("artifactId",module),("version",version),("packaging",packaging)):
            require(pom_text(pom,tag,"jar" if tag=="packaging" else None)==value,"POM coordinate/packaging mismatch")
        if module==MODULE+"-android":
            expected_deps = [(d["group"],d["module"]+("-jvm" if d["group"]=="org.jetbrains.kotlinx" else ""),d["version"]["requires"],"runtime")
                             for d in next(v for v in variants.values() if v["name"]=="androidRuntimeElements-published")["dependencies"]]
            require(len(pom.findall("m:dependencies",NS))==1,"missing/duplicate Android POM dependencies")
            actual_deps = [tuple(pom_text(e,tag) for tag in ("groupId","artifactId","version","scope"))
                           for e in pom.findall("m:dependencies/m:dependency",NS)]
            require(actual_deps==expected_deps,"Android POM dependency mismatch")


def stage_publication(repo, destination, group, version, build_dir):
    require(not destination.exists() and not destination.is_symlink(),"stage destination exists")
    files=read_publication(repo,group,version)
    verify_graph(files,group,version)
    module=MODULE+"-android"; stem=f"{module}-{version}"
    raw=files[module][stem+".aar"]
    # The publication AAR must be the actual selected Toolchain release
    # output, not merely a ZIP with self-authored valid metadata.
    release=build_dir/"tasks/_tinyasr-kmp_aarAndroidRelease/tinyasr-kmp-jvm.aar"
    require(raw==regular(release),"publication AAR differs from registered build")
    destination.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="android-stage-",dir=destination.parent) as td:
        workspace=Path(td)
        native=verify_links(build_dir,workspace)
        packed=relocate(raw,native)
        files[module][stem+".aar"]=packed
        metadata=json.loads(files[module][stem+".module"],object_pairs_hook=unique)
        for variant in metadata["variants"]:
            for ref in variant["files"]:
                ref["size"]=len(packed)
                for a in ALG: ref[a]=sha(packed,a)
        files[module][stem+".module"]=(json.dumps(metadata,indent=2)+"\n").encode()
        verify_graph(files,group,version)
        tree=workspace/"repository"; paths=[]
        for name,members in files.items():
            directory=tree.joinpath(*group.split("."),name,version)
            directory.mkdir(parents=True)
            for filename,data in members.items():
                path=directory/filename; path.write_bytes(data); paths.append(path)
                for a in ALG:
                    check=directory/(filename+"."+a); check.write_text(sha(data,a)+"\n"); paths.append(check)
        (tree/"SHA256SUMS").write_text("".join(f"{b.digest(p)}  {p.relative_to(tree).as_posix()}\n" for p in sorted(paths)))
        b.rename_exclusive(tree,destination)
    print("Staged Android AAR",sha(packed),len(packed),"final files",len(paths)+1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    res = sub.add_parser("resources")
    res.add_argument("--arm", type=Path, required=True)
    res.add_argument("--x64", type=Path, required=True)
    res.add_argument("--output", type=Path, required=True)
    aar = sub.add_parser("aar")
    aar.add_argument("--build-dir", type=Path, required=True)
    aar.add_argument("--input", type=Path, required=True)
    aar.add_argument("--output", type=Path, required=True)
    stage = sub.add_parser("stage")
    stage.add_argument("--build-dir", type=Path, required=True)
    stage.add_argument("--repo", type=Path, required=True)
    stage.add_argument("--output", type=Path, required=True)
    stage.add_argument("--group", required=True)
    stage.add_argument("--version", required=True)
    args = parser.parse_args()
    try:
        if args.command == "resources":
            link_resources(args.arm, args.x64, args.output)
        elif args.command == "stage":
            stage_publication(args.repo,args.output,args.group,args.version,args.build_dir)
        else:
            require(not args.output.exists() and not args.output.is_symlink(), "AAR output exists")
            allowed = {args.build_dir.absolute()/f"tasks/_tinyasr-kmp_aarAndroid{kind}/tinyasr-kmp-jvm.aar"
                       for kind in ("Debug","Release")}
            require(args.input.absolute() in allowed and args.input.is_file() and not args.input.is_symlink(),
                    "input must be registered raw Android AAR output")
            args.output.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(prefix="android-aar-", dir=args.output.parent) as td:
                workspace = Path(td)
                native = verify_links(args.build_dir, workspace)
                packed = relocate(args.input.read_bytes(), native)
                candidate = workspace/"artifact.aar"
                candidate.write_bytes(packed)
                b.rename_exclusive(candidate, args.output)
            print("AAR sha256", sha(packed), "size", len(packed))
        return 0
    except (ValueError, OSError, KeyError, ET.ParseError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        print(f"Android package FAIL: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
