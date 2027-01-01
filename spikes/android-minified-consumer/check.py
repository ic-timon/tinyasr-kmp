#!/usr/bin/env python3
"""Private minified Android consumer package verification only; never adb."""
import argparse
import hashlib
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
sys.dont_write_bytecode=True
sys.path.insert(0,str(ROOT/"model-packs/jvm"))
from packs import OPTIONAL_PINS, new_output, ordinary_path, hash_stream, pinned

PCM={"size":482560,"sha256":"06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f"}
JNI="top.aporia.tinyasr.internal.jni."
BINDINGS=JNI+"JniBindings"
ERRORS=(JNI+"NativeProtocolException",JNI+"NativeLimitException")
ENTRY="spike.minifiedsdk.MinifiedProbe"
NATIVE={
    "version":"()I", "openModel":"([B[B[B)J", "modelLangCount":"(J)I",
    "modelLang":"(JI)[B", "modelChunkMs":"(J)I", "openLid":"([B[B)J",
    "createSessionWithContext":"(JI[BI[B[B[BF)J", "push":"(JI[FII)[B",
    "fileNext":"(J)[B", "finish":"(JI)[B", "detect":"(J[FII[B[F)[B",
    "closeHandle":"(JI)V",
}


def private(path):
    if not path.resolve().is_relative_to(Path("/tmp").resolve()):
        raise ValueError("private scratch only")


def prepare(fixture,output):
    private(output)
    new_output(output)
    ordinary_path(fixture,directory=False)
    with fixture.open("rb") as stream:
        if hash_stream(stream,PCM["size"])!=PCM:
            raise ValueError("PCM pin differs")
    output.mkdir(mode=0o700)
    for filename in ("build.gradle.kts","settings.gradle.kts","src/main/AndroidManifest.xml",
                     "src/main/kotlin/spike/minifiedsdk/MinifiedProbe.kt"):
        target=output/filename;target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(HERE/filename,target)
    assets=output/"src/main/assets/tinyasr-fixture";assets.mkdir(parents=True)
    shutil.copyfile(fixture,assets/"en.f32le")
    with (assets/"en.f32le").open("rb") as stream:
        if hash_stream(stream,PCM["size"])!=PCM:
            raise ValueError("copied PCM pin differs")
    shutil.copyfile(ROOT/"tests/fixtures/NOTICE.md",assets/"NOTICE.md")


def descriptor(name):
    return "L"+name.replace(".","/")+";"


def dex_classes(text):
    """Read declarations from the installed SDK dexdump, not string-pool hits."""
    blocks=re.split(r"^  Class descriptor\s+: '([^']+)'\s*$",text,flags=re.MULTILINE)
    result={}
    for name,body in zip(blocks[1::2],blocks[2::2]):
        if name in result:
            raise ValueError("duplicate DEX class declaration")
        methods=[]
        for method,signature,flags in re.findall(
                r"^      name\s+: '([^']+)'\n      type\s+: '(\([^']+)'\n      access\s+: (0x[0-9a-fA-F]+) ",
                body,re.MULTILINE):
            methods.append((method,signature,int(flags,16)))
        result[name]=methods
    if not result:
        raise ValueError("no DEX declarations")
    return result


def check_native(classes):
    def methods(name):
        if descriptor(name) not in classes:
            raise ValueError("missing preserved DEX class "+name)
        return classes[descriptor(name)]
    native=[(name,sig) for name,sig,flags in methods(BINDINGS) if flags & 0x0100]
    if len(native)!=len(NATIVE) or dict(native)!=NATIVE:
        raise ValueError("JNI native method names/signatures differ")
    for error in ERRORS:
        if not any(name=="<init>" and sig=="(Ljava/lang/String;)V" and flags&1
                   for name,sig,flags in methods(error)):
            raise ValueError("missing JNI exception string constructor")
    for name,sig in (("onCreate","(Landroid/os/Bundle;)V"),("onStart","()V")):
        if not any(m==name and s==sig and flags&1 for m,s,flags in methods(ENTRY)):
            raise ValueError("manifest instrumentation entry missing")
    if any("JniTestBindings;" in name or "JvmRuntime;" in name for name in classes):
        raise ValueError("unexpected test/desktop DEX class")


def check_mapping(mapping,configuration,usage,classes,consumer_rules):
    if not mapping.startswith("# compiler: R8\n"):
        raise ValueError("not an R8 mapping")
    names=dict(re.findall(r"^(\S+) -> (\S+):$",mapping,re.MULTILINE))
    for name in (BINDINGS,*ERRORS,ENTRY):
        if names.get(name)!=name:
            raise ValueError("required mapping identity differs")
    for name in ("top.aporia.tinyasr.ModelStore","top.aporia.tinyasr.AndroidModelFs",JNI+"JniSession"):
        mapped=names.get(name)
        if mapped is None or mapped==name or descriptor(mapped) not in classes:
            raise ValueError("expected actual SDK obfuscation missing")
    binding_block=mapping.split(BINDINGS+" -> "+BINDINGS+":",1)[1].split("\ntop.aporia.tinyasr.",1)[0]
    # The ordinary Kotlin wrapper was optimized for this demo's actual
    # default context arguments; the JNI native descriptor stays full.
    wrapper=re.search(r"long createSession\(long,int,byte\[\],int,byte\[\],byte\[\],byte\[\],float\).* -> (\w+)\n\s+# .*residualsignature.*\(JI\[BI\)J",binding_block)
    if not wrapper or not any(name==wrapper.group(1) and sig=="(JI[BI)J" and not flags&0x0100
                              for name,sig,flags in classes[descriptor(BINDINGS)]):
        raise ValueError("expected ordinary optimized JNI wrapper differs")
    if not re.search(r"^top\.aporia\.tinyasr\.",usage,re.MULTILINE):
        raise ValueError("no SDK removal in R8 usage evidence")
    for rule in re.findall(r"(?m)^-keep[^\n]+\{\n[^}]+\}",consumer_rules):
        if rule not in configuration:
            raise ValueError("SDK consumer rule missing from actual R8 configuration")
    if "-dontobfuscate" in configuration or "-dontshrink" in configuration or "-dontoptimize" in configuration:
        raise ValueError("R8 optimization/shrinking/obfuscation explicitly disabled")
    print("PASS R8 mapping native identities, actual retained obfuscated SDK classes, SDK removal and optimized Kotlin wrapper")


def check_apk(core,apk,build_tools,mapping,configuration,usage):
    for path in (apk,mapping,configuration,usage):
        private(path);ordinary_path(path,directory=False)
    ordinary_path(core,directory=False)
    expected={}
    for name in ("common","latin"):
        for file in OPTIONAL_PINS[name][2]:
            expected[f"assets/tinyasr-models/{name}/{file}.pack"]=pinned(file)[0]
    expected["assets/tinyasr-fixture/en.f32le"]=PCM
    notices={"assets/tinyasr-fixture/NOTICE.md":ROOT/"tests/fixtures/NOTICE.md"}
    for name in ("common","latin"):
        for filename,source in (("LICENSE-SDK.txt",ROOT/"LICENSE"),
                                ("LICENSE-models.txt",ROOT/"docs/third-party/licenses/tinyasr-models-Apache-2.0.txt"),
                                ("NOTICE.md",ROOT/"docs/third-party/NOTICE.md")):
            notices[f"assets/tinyasr-model-licenses/{name}/{filename}"]=source
        if name=="common":
            for filename in ("silero-vad-MIT.txt","whisper-MIT.txt"):
                notices[f"assets/tinyasr-model-licenses/{name}/{filename}"]=ROOT/"docs/third-party/licenses"/filename
    with zipfile.ZipFile(core) as source, zipfile.ZipFile(apk) as archive, apk.open("rb") as raw:
        names=archive.namelist()
        if len(names)!=len(set(names)) or len(source.namelist())!=len(set(source.namelist())):
            raise ValueError("duplicate APK/AAR member")
        rules=source.read("proguard.txt")
        if rules!=(ROOT/"native-build/android-consumer.pro").read_bytes():
            raise ValueError("AAR consumer rules differ")
        assets={name for name in names if name.startswith("assets/") and not name.endswith("/")}
        if assets != expected.keys() | notices.keys():
            raise ValueError("unexpected selected asset set")
        for name,pin in expected.items():
            with archive.open(name) as stream:
                if hash_stream(stream,pin["size"])!={k:pin[k] for k in ("size","sha256")}:
                    raise ValueError("APK asset pin differs")
        for name,path in notices.items():
            body=path.read_bytes()
            if archive.getinfo(name).file_size!=len(body) or archive.read(name)!=body:
                raise ValueError("APK notice differs")
        libs={n for n in names if n.startswith("lib/") and not n.endswith("/")}
        if libs!={f"lib/{abi}/libtinyasr-jni.so" for abi in ("arm64-v8a","x86_64")}:
            raise ValueError("unexpected JNI payload set")
        for name in sorted(libs):
            info=archive.getinfo(name)
            data=archive.read(name)
            if info.compress_type!=zipfile.ZIP_STORED or data!=source.read(name.replace("lib/","jni/",1)):
                raise ValueError("APK JNI payload differs")
            raw.seek(info.header_offset);header=raw.read(30)
            if header[:4]!=b"PK\x03\x04":
                raise ValueError("invalid JNI ZIP header")
            n,e=struct.unpack_from("<HH",header,26)
            offset=info.header_offset+30+n+e
            if offset%16384:
                raise ValueError("JNI is not 16KiB ZIP aligned")
            print(name,len(data),hashlib.sha256(data).hexdigest(),"offset",offset)
        if any(n.upper().startswith("META-INF/") and n.upper().endswith((".RSA",".DSA",".EC",".SF")) for n in names):
            raise ValueError("APK unexpectedly signed")
        raw.seek(archive.start_dir-16)
        if raw.read(16)==b"APK Sig Block 42":
            raise ValueError("APK signing block unexpectedly present")
        classes={}
        with tempfile.TemporaryDirectory(prefix="dex-",dir=apk.parent) as tmp:
            dex=[n for n in names if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex",n)]
            if not dex:
                raise ValueError("no DEX")
            for name in dex:
                if archive.getinfo(name).file_size>16*1024*1024:
                    raise ValueError("oversized demo DEX")
                path=Path(tmp)/name;path.write_bytes(archive.read(name))
                text=subprocess.check_output([str(build_tools/"dexdump"),str(path)],text=True)
                found=dex_classes(text)
                if classes.keys() & found.keys():
                    raise ValueError("duplicate cross-DEX declaration")
                classes.update(found)
        check_native(classes)
        check_mapping(mapping.read_text(),configuration.read_text(),usage.read_text(),classes,rules.decode())
    permissions=subprocess.check_output([str(build_tools/"aapt2"),"dump","permissions",str(apk)],text=True)
    if permissions.strip()!="package: spike.minifiedsdk":
        raise ValueError("unexpected manifest permissions")
    manifest=subprocess.check_output([str(build_tools/"aapt2"),"dump","xmltree",str(apk),"--file","AndroidManifest.xml"],text=True)
    if (re.findall(r"^\s+E: ([\w-]+) ",manifest,re.MULTILINE)!=["manifest","uses-sdk","instrumentation","application"]
            or ':name(0x01010003)=".MinifiedProbe"' not in manifest
            or ':targetPackage(0x01010021)="spike.minifiedsdk"' not in manifest):
        raise ValueError("unexpected manifest entrypoint")
    subprocess.run([str(build_tools/"zipalign"),"-c","-P","16","4",str(apk)],check=True)
    print("PASS exact 12 native DEX signatures, two exception constructors, selected assets/notices, unsigned APK, no permissions; NOT RUN")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="action",required=True)
    pre=sub.add_parser("prepare")
    for name in ("fixture","output"):
        pre.add_argument("--"+name,type=Path,required=True)
    check=sub.add_parser("verify")
    for name in ("core","apk","build-tools","mapping","configuration","usage"):
        check.add_argument("--"+name,type=Path,required=True)
    a=p.parse_args()
    if a.action=="prepare":
        prepare(a.fixture,a.output)
    else:
        check_apk(a.core,a.apk,a.build_tools,a.mapping,a.configuration,a.usage)
