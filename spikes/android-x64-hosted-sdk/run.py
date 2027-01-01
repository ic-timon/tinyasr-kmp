#!/usr/bin/env python3
"""Ephemeral x86 Android development-only SDK build/run; no production attestation."""
import gzip
import hashlib
import importlib.util
import json
import os
import posixpath
import re
import shutil
import signal
import socket
import stat
import struct
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.request
import uuid
import zipfile
from pathlib import Path, PurePosixPath

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
sys.dont_write_bytecode=True
import preflight as pre
sys.path.insert(0,str(ROOT/"native-build"));import build as b
sys.path.insert(0,str(ROOT/"ci"));import validate as ci

def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path)
    m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m

def run(*args,cwd=None,env=None,timeout=300,capture=False):
    result=subprocess.run([str(x) for x in args],cwd=cwd,env=env,timeout=timeout,check=True,
                          stdout=subprocess.PIPE if capture else None,stderr=subprocess.STDOUT if capture else None,text=True)
    return result.stdout.strip() if capture else None

def download(work,record,hosts):
    filename=record["url"].split("/")[-1]
    p=work/filename
    h=hashlib.sha256();legacy=hashlib.sha1();size=0
    with urllib.request.urlopen(record["url"],timeout=90) as response,p.open("xb") as out:
        b.require(pre.official_url(response.geturl(),hosts),"unexpected archive redirect")
        b.require(response.headers.get("Content-Length")==str(record["size"]),"archive content length differs")
        while chunk:=response.read(1<<20):
            size+=len(chunk);b.require(size<=record["size"],"archive exceeds exact approved size")
            h.update(chunk);legacy.update(chunk);out.write(chunk)
    b.require(size==record["size"] and ("sha1" not in record or legacy.hexdigest()==record["sha1"]) and
              ("sha256" not in record or h.hexdigest()==record["sha256"]),"official archive pin differs")
    print("VERIFIED exact download",filename,size,"SHA256",h.hexdigest(),flush=True)
    return p

def unzip(p,dest,max_expanded):
    dest.mkdir(mode=0o700)
    with zipfile.ZipFile(p) as z:
        total=sum(i.file_size for i in z.infolist())
        b.require(total<=max_expanded and shutil.disk_usage(dest).free>=total+4*1024**3,"archive expansion or remaining workspace bound")
        names=set();links=set()
        for i in z.infolist():
            n=i.filename.rstrip("/");parts=PurePosixPath(n).parts
            b.require(n and not n.startswith("/") and "\\" not in n and ".." not in parts and n not in names
                      and not i.flag_bits&1,"unsafe official ZIP entry")
            names.add(n)
            if stat.S_ISLNK(i.external_attr>>16):
                b.require(i.file_size<=4096,"oversized symlink")
                target=z.read(i).decode("utf-8");resolved=posixpath.normpath(posixpath.join(posixpath.dirname(n),target))
                b.require(not target.startswith("/") and resolved.split("/")[0]==parts[0],"unsafe symlink target")
                links.add(n)
        b.require(not any(str(parent) in links for n in names for parent in PurePosixPath(n).parents),"ZIP member below symlink")
    # Official exact hash verified; unzip preserves executable modes/symlinks.
    run("/usr/bin/unzip","-q",p,"-d",dest,timeout=180)
    p.unlink() # only this verified, exclusively owned archive
    children=list(dest.iterdir())
    b.require(len(children)==1 and children[0].is_dir() and not children[0].is_symlink(),"unexpected official package layout")
    return children[0]

def sdk_copy(sdk,existing,parts):
    for part in parts:
        src=existing/part
        b.require(src.is_dir(),"existing SDK view part missing")
        target=sdk/part;target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copytree(src,target)


def install_package(work,sdk,index,record):
    p=download(work,record,{"dl.google.com"})
    top=unzip(p,work/("extract-"+str(index)),6*1024**3)
    relative=("ndk/28.2.13676358","emulator","system-images/android-36/default/x86_64")[index]
    dest=sdk/relative;dest.parent.mkdir(parents=True,exist_ok=True)
    top.rename(dest)
    props=(dest/"source.properties").read_text()
    expected=("28.2.13676358","37.3.10","2")[index]
    b.require(re.search(r"(?m)^Pkg.Revision\s*=\s*"+re.escape(expected)+r"\s*$",props),"extracted SDK revision differs")


def install_gradle(work,gradle,record):
    if gradle is None:
        p=download(work,record,record["hosts"])
        gradle=unzip(p,work/"gradle-tool",1024**3)/"bin/gradle"
    b.require(gradle.is_file(),"Gradle executable missing")
    return gradle

def rust_tools(work,record):
    rustup=shutil.which("rustup")
    b.require(rustup is not None,"existing rustup required")
    env=dict(os.environ,RUSTUP_HOME=str(work/"rustup"),CARGO_HOME=str(work/"cargo"))
    run(rustup,"toolchain","install","1.98.0","--profile","minimal","--no-self-update",env=env,timeout=300)
    rust=Path(run(rustup,"which","--toolchain","1.98.0","rustc",env=env,capture=True)).parent.parent
    p=download(work,record,record["hosts"]);dest=work/"rust-target";dest.mkdir()
    with tarfile.open(p,"r:xz") as t:
        b.require(sum(x.size for x in t.getmembers())<1024**3,"Rust target expansion too large")
        t.extractall(dest,filter="data")
    p.unlink()
    top=list(dest.iterdir())
    b.require(len(top)==1 and (top[0]/"install.sh").is_file(),"unexpected Rust target package")
    run("/bin/sh",top[0]/"install.sh","--prefix="+str(rust),"--disable-ldconfig",cwd=top[0],env=env)
    os.environ["TINYASR_RUST_TOOLCHAIN_DIR"]=str(rust)
    b.require(any((rust/"lib/rustlib/x86_64-linux-android/lib").glob("libstd-*.rlib")),"Rust target missing")
    return rust

def native(work,sdk,rust):
    checkout=work/"source";ci.fetch_source(checkout)
    source=work/"pinned"
    # Prepare helper does not require Mac host; exact pinned source bytes.
    b.require(run("git","-C",checkout,"rev-parse","HEAD",capture=True)==ci.UPSTREAM["source"]["commit"] and
              run("git","-C",checkout,"rev-parse","HEAD^{tree}",capture=True)==ci.UPSTREAM["source"]["tree"],"pinned source commit/tree")
    source.mkdir()
    for filename,pin in b.source_manifest(ci.UPSTREAM).items():
        if filename=="Cargo.lock":continue
        src=checkout/filename;dst=source/filename
        b.require(src.is_file() and not src.is_symlink(),"pinned source path")
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(src,dst)
        b.require(b.identity(dst)==pin,"pinned source bytes differ")
    b.reject_ambient_cargo_config(source)
    rust_dir,lexical,rustver,cargover=b.rust_toolchain(ci.LOCK)
    llvm=sdk/"ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64"
    clang=llvm/"bin/x86_64-linux-android23-clang";nm=llvm/"bin/llvm-nm"
    flags=[x.format(source=source,work=work,rust_dir=rust_dir,rust_lexical=lexical) for x in b.RUST_FLAGS]
    env=b.build_env(rust_dir,work,flags)
    env["CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER"]=str(clang)
    run(rust/"bin/cargo","generate-lockfile","--offline",cwd=source,env=env)
    b.verify_source(source,ci.UPSTREAM)
    run(rust/"bin/cargo",*b.CARGO_ARGS,"--target","x86_64-linux-android",cwd=source,env=env)
    archive=work/"target/x86_64-linux-android/release/libtinyasr.a"
    observed=b.identity(archive);members=b.archive_arch(archive,"android-x86_64")
    exports=b.exported(archive,"android-x86_64",nm);b.require(set(exports)==b.EXPORTS,"C ABI exports differ")
    jni=load("jni",ROOT/"native-build/jni-link.py")
    exportsfile=work/"exports.map";exportsfile.write_text("{ global: "+"; ".join(sorted(jni.NAMES))+"; local: *; };\n")
    java=Path(os.environ["JAVA_HOME"]);lib=work/"libtinyasr-jni.so"
    b.require(b.identity(archive)==observed,"fresh candidate changed")
    run(clang,"-std=c11","-O2","-Wall","-Wextra","-Werror","-fPIC","-fvisibility=hidden",
        "-I",source/"include","-I",java/"include","-I",java/"include/linux","-shared",ROOT/"native-build/jni/bridge.c",
        "-Wl,--no-undefined","-Wl,--whole-archive",archive,"-Wl,--no-whole-archive","-Wl,-z,max-page-size=16384",
        "-Wl,-z,common-page-size=16384","-Wl,-soname,libtinyasr-jni.so","-Wl,-s","-Xlinker","--version-script",
        "-Xlinker",exportsfile,"-ldl","-llog","-lm","-o",lib)
    b.require(jni.jni_symbols(nm,"android-x86_64",lib)==jni.NAMES,"JNI exports differ")
    package=load("android_package",ROOT/"native-build/android-package.py")
    align=package.elf(lib.read_bytes(),"x86_64")
    dynamic=run(llvm/"bin/llvm-readelf","-d",lib,capture=True)
    needed=re.findall(r"\(NEEDED\).*?\[(.*?)\]",dynamic)
    b.require(set(needed)=={"libdl.so","liblog.so","libm.so","libc.so"} and len(needed)==4 and
              "RPATH" not in dynamic and "RUNPATH" not in dynamic,"unexpected Android dependency closure")
    print("ANDROID x64 observed development native (not attested)",json.dumps({
        "source":ci.UPSTREAM["source"]["commit"],"tree":ci.UPSTREAM["source"]["tree"],
        "rust":rustver,"cargo":cargover,"clang":run(clang,"--version",capture=True).splitlines()[0],
        "archive":observed,"members":members,"CExports":len(exports),"JNIExports":len(jni.NAMES),
        "library":b.identity(lib),"alignments":align,"needed":sorted(needed)},sort_keys=True),flush=True)
    return lib,package

def stage_sdk(work,env,lib,package):
    producer=work/"core-producer";mod=producer/"tinyasr-kmp";(mod/"src").mkdir(parents=True)
    for frag in ("src","src@jni","src@android"):
        root=ROOT/"tinyasr-kmp"/frag
        for path in root.rglob("*.kt"):
            dest=(mod/"src" if frag=="src" else mod/"src@android")/path.relative_to(root)
            b.require(not dest.exists(),"overlapping Android source fragment")
            dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(path,dest)
    original=(ROOT/"tinyasr-kmp/module.yaml").read_text()
    deps=original[original.index("dependencies:"):original.index("test-dependencies:")]
    (mod/"module.yaml").write_text("product:\n  type: kmp/lib\n  platforms: [android]\n"+deps+
        'settings:\n  kotlin:\n    version: 2.5.0\n  jvm:\n    jdk:\n      version: 21\n      selectionMode: javaHome\n    release: 21\n  android:\n    namespace: top.aporia.tinyasr\n    minSdk: 23\n    compileSdk: 36\n    targetSdk: 36\n    buildToolsVersion: "36.0.0"\n')
    (producer/"project.yaml").write_text("modules: [tinyasr-kmp]\n")
    shutil.copy2(ROOT/"kotlin",producer/"kotlin")
    build=work/"core-build";run(*ci.cli(producer,env,"build","-p","android","--build-dir="+str(build)),cwd=producer,env=env,timeout=600)
    raw=build/"tasks/_tinyasr-kmp_aarAndroidDebug/tinyasr-kmp-jvm.aar"
    entries=package.read_zip(raw.read_bytes());b.require(set(entries)==package.AAR_INPUT,"raw Android target AAR entries")
    package.manifest(entries["AndroidManifest.xml"])
    jar=package.read_zip(entries[package.NESTED]);nonclasses={n for n in jar if not n.endswith(".class")}
    b.require(len(nonclasses)==2 and "META-INF/MANIFEST.MF" in nonclasses and
              any(re.fullmatch(r"META-INF/(?:[A-Za-z0-9_.]+_)?tinyasr-kmp\.kotlin_module",n) for n in nonclasses)
              and all(v.startswith(b"\xca\xfe\xba\xbe") for n,v in jar.items() if n.endswith(".class")),"Android source projection code payload")
    for n in ("top/aporia/tinyasr/internal/jni/JniBindings.class","top/aporia/tinyasr/internal/jni/AndroidRuntime.class","top/aporia/tinyasr/ModelSet.class"):
        b.require(n in jar,"missing Android public SDK classes")
    b.require(not any("JniTestBindings" in n or "JvmRuntime" in n or n.endswith((".so",".dylib",".a",".tzf",".onnx",".tpar",".bin")) for n in jar),"wrong Android projection payload")
    entries["jni/x86_64/libtinyasr-jni.so"]=lib.read_bytes()
    entries["proguard.txt"]=(ROOT/"native-build/android-consumer.pro").read_bytes()
    aar=work/"core-x86-development.aar";aar.write_bytes(package.zip_bytes(entries))
    packs=load("android_packs",ROOT/"model-packs/android/packs.py")
    # Distinct private core coordinate in this isolated development build only;
    # no production dual-ABI AAR verifier is modified or claimed.
    packs.CORE=(packs.GROUP,"tinyasr-kmp-android-x64-development","0.0.1-development")
    repo=work/"maven"
    deps=(( "org.jetbrains.kotlinx","kotlinx-serialization-json-jvm","1.11.0","runtime"),
          ("org.jetbrains.kotlinx","kotlinx-coroutines-core-jvm","1.10.2","compile"),
          *(("org.jetbrains.kotlin",name,"2.5.0","runtime") for name in ("kotlin-stdlib","kotlin-stdlib-jdk7","kotlin-stdlib-jdk8")))
    packs.write_coordinate(repo,packs.CORE,aar,deps)
    print("x86-only development core AAR",b.identity(aar),flush=True)
    helper=load("selective_models",ROOT/"spikes/linux-selective-jvm-packs/run.py")
    models=helper.fetch_models(work);pcm=helper.prepare_pcm(work)
    bindings=work/"bindings";packs.prepare(bindings,["latin"])
    bindingbuild=work/"binding-build";run(*ci.cli(bindings,env,"build","-p","android","--build-dir="+str(bindingbuild)),cwd=bindings,env=env,timeout=600)
    packrepo=work/"pack-repo";packs.stage(bindingbuild,models,packrepo,["latin"])
    group=packrepo/packs.GROUP.replace(".","/")
    for coordinate in group.iterdir():shutil.copytree(coordinate,repo/packs.GROUP.replace(".","/")/coordinate.name)
    return aar,pcm,repo

def build_apk(work,env,sdk,gradle,core,pcm,repo):
    check=load("minified_check",ROOT/"spikes/android-minified-consumer/check.py")
    app=work/"app";check.prepare(pcm,app)
    shutil.copyfile(HERE/"MinifiedProbe.kt",app/"src/main/kotlin/spike/minifiedsdk/MinifiedProbe.kt")
    path=app/"build.gradle.kts";text=path.read_text()
    b.require(text.count('listOf("arm64-v8a", "x86_64")')==1,"unexpected consumer ABI template")
    path.write_text(text.replace('listOf("arm64-v8a", "x86_64")','listOf("x86_64")'))
    child=dict(env,HOME=str(work/"consumer-home"),ANDROID_HOME=str(sdk),ANDROID_SDK_ROOT=str(sdk))
    Path(child["HOME"]).mkdir()
    for name in ("ANDROID_NDK_HOME","TINYASR_RUST_TOOLCHAIN_DIR","RUSTUP_HOME","CARGO_HOME"):child.pop(name,None)
    run(gradle,"--no-daemon","-Duser.home="+child["HOME"],"-Pandroid.builder.sdkDownload=false",
        "-PfixtureRepo="+str(repo),"packageRelease","-x","lintVitalRelease",cwd=app,env=child,timeout=900)
    apk=app/"build/outputs/apk/release/android-minified-consumer-release-unsigned.apk"
    bt=sdk/"build-tools/36.0.0"
    with zipfile.ZipFile(apk) as z,zipfile.ZipFile(core) as a,apk.open("rb") as f:
        names=z.namelist();b.require(len(names)==len(set(names)),"duplicate APK entries")
        lib="lib/x86_64/libtinyasr-jni.so";b.require({n for n in names if n.startswith("lib/") and not n.endswith("/")}=={lib},"APK must contain only x86_64 JNI")
        i=z.getinfo(lib);b.require(i.compress_type==zipfile.ZIP_STORED and z.read(lib)==a.read("jni/x86_64/libtinyasr-jni.so"),"APK JNI differs")
        f.seek(i.header_offset);header=f.read(30);n,e=struct.unpack_from("<HH",header,26);offset=i.header_offset+30+n+e
        b.require(header[:4]==b"PK\x03\x04" and offset%16384==0,"APK JNI ZIP alignment")
        packs=load("verify_jvm_pins",ROOT/"model-packs/jvm/packs.py")
        expected={f"assets/tinyasr-models/{name}/{p}.pack":packs.pinned(p)[0] for name in ("common","latin") for p in packs.OPTIONAL_PINS[name][2]}
        actual={n for n in names if n.startswith("assets/tinyasr-models/") and not n.endswith("/")}
        b.require(actual==expected.keys(),"APK selected model assets differ")
        for name,pin in expected.items():
            with z.open(name) as stream:b.require(packs.hash_stream(stream,pin["size"])=={k:pin[k] for k in ("size","sha256")},"APK pin differs")
        pcm_bytes=z.read("assets/tinyasr-fixture/en.f32le")
        b.require(len(pcm_bytes)==check.PCM["size"] and hashlib.sha256(pcm_bytes).hexdigest()==check.PCM["sha256"],"APK PCM differs")
        notices={"assets/tinyasr-fixture/NOTICE.md":ROOT/"tests/fixtures/NOTICE.md"}
        for name in ("common","latin"):
            for filename,path in (("LICENSE-SDK.txt",ROOT/"LICENSE"),
                                  ("LICENSE-models.txt",ROOT/"docs/third-party/licenses/tinyasr-models-Apache-2.0.txt"),
                                  ("NOTICE.md",ROOT/"docs/third-party/NOTICE.md")):
                notices[f"assets/tinyasr-model-licenses/{name}/{filename}"]=path
            if name=="common":
                for filename in ("silero-vad-MIT.txt","whisper-MIT.txt"):
                    notices[f"assets/tinyasr-model-licenses/{name}/{filename}"]=ROOT/"docs/third-party/licenses"/filename
        b.require({n for n in names if n.startswith("assets/") and not n.endswith("/")}==
                  expected.keys()|notices.keys()|{"assets/tinyasr-fixture/en.f32le"},"unexpected APK asset/notice set")
        for name,path in notices.items():b.require(z.read(name)==path.read_bytes(),"APK notice differs")
        classes={}
        dexdir=work/"dex";dexdir.mkdir()
        for name in names:
            if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex",name):
                dest=dexdir/name;dest.write_bytes(z.read(name))
                found=check.dex_classes(run(bt/"dexdump",dest,capture=True));b.require(not classes.keys()&found.keys(),"duplicate DEX class");classes.update(found)
        check.check_native(classes)
        mapping=app/"build/outputs/mapping/release/mapping.txt"
        text=mapping.read_text();b.require(text.startswith("# compiler: R8\n"),"missing R8 mapping")
        for n in (check.BINDINGS,*check.ERRORS,check.ENTRY):b.require(f"{n} -> {n}:" in text,"JNI mapping identity differs")
        mapping_names=dict(re.findall(r"^(\S+) -> (\S+):$",text,re.MULTILINE))
        model_store="top.aporia.tinyasr.ModelStore"
        mapped=mapping_names.get(model_store)
        b.require(mapped and mapped!=model_store and check.descriptor(mapped) in classes,"R8 ordinary SDK obfuscation not observed")
        config=(mapping.parent/"configuration.txt").read_text()
        for rule in re.findall(r"(?m)^-keep[^\n]+\{\n[^}]+\}",(ROOT/"native-build/android-consumer.pro").read_text()):
            b.require(rule in config,"SDK consumer rule absent from R8 configuration")
        print("PASS actual minified x86 APK native DEX signatures, selected assets, exact JNI bytes, 16KiB file alignment",offset,flush=True)
    b.require(run(bt/"aapt2","dump","permissions",apk,capture=True)=="package: spike.minifiedsdk","APK permissions differ")
    run(bt/"zipalign","-c","-P","16","4",apk)
    # Explicit test-only ephemeral local signing for installation. No user signing credentials.
    key=work/"test-signing.jks";signed=work/"test-sdk.apk"
    run(Path(os.environ["JAVA_HOME"])/"bin/keytool","-genkeypair","-keystore",key,"-storepass","android",
        "-alias","ephemeral-sdk","-keypass","android","-keyalg","RSA","-keysize","2048","-validity","1","-dname","CN=Disposable SDK Test")
    run(bt/"apksigner","sign","--ks",key,"--ks-pass","pass:android","--key-pass","pass:android","--out",signed,apk)
    run(bt/"apksigner","verify",signed);run(bt/"zipalign","-c","-P","16","4",signed)
    with zipfile.ZipFile(apk) as before,zipfile.ZipFile(signed) as after:
        expected_payload={n for n in before.namelist() if not n.endswith("/")}
        b.require(all(n in after.namelist() and before.read(n)==after.read(n) for n in expected_payload),"test signing altered APK payload")
    print("Actual ephemeral signed test APK (not release)",b.identity(signed),flush=True)
    return signed

def main():
    runner=pre.runner_root()
    work=Path(tempfile.mkdtemp(prefix="tinyasr-android-x64-",dir="/tmp")).resolve()
    b.require(shutil.disk_usage(work).free>=pre.MIN_FREE,"BLOCKED insufficient actual scratch disk")
    with pre.kvm_access():
        existing,gradle=pre.host()
        gmeta=pre.gradle_metadata() if gradle is None else None
        records=pre.checked_packages();rmeta=pre.rust_target_metadata()
        ci.require_clean_checkout();env=ci.env_for(work,"android-x64-development")
        ci.preflight("common-jvm",env)
        sdk=work/"sdk";sdk.mkdir()
        # Emulator executable gate first: only the exact 350MB emulator
        # archive. No image, NDK, Gradle, Rust or model data until it runs.
        install_package(work,sdk,1,records[1])
        from emulator_deps import version_gate
        dirs=version_gate(work,sdk)
        sdk_copy(sdk,existing,("platform-tools",))
        install_package(work,sdk,2,records[2])
        env.update(ANDROID_HOME=str(sdk),ANDROID_SDK_ROOT=str(sdk),ANDROID_USER_HOME=str(work/"android-user"),
                   ANDROID_AVD_HOME=str(work/"avd"),ANDROID_EMULATOR_HOME=str(work/"android-user"))
        for name in ("android-user","avd"): (work/name).mkdir(mode=0o700)
        def build_after_guest_boot():
            # Only reached after actual owned guest architecture/API/page
            # and boot/readiness check; no expensive build tooling first.
            sdk_copy(sdk,existing,("platforms/android-36","build-tools/36.0.0","licenses"))
            install_package(work,sdk,0,records[0])
            pinned_gradle=install_gradle(work,gradle,gmeta)
            rust=rust_tools(work,rmeta)
            lib,package=native(work,sdk,rust)
            core,pcm,repo=stage_sdk(work,env,lib,package)
            return build_apk(work,env,sdk,pinned_gradle,core,pcm,repo)
        from emulator import runtime
        runtime(work,sdk,build_after_guest_boot,dirs)


if __name__=="__main__":
    def interrupted(_signum,_frame):raise KeyboardInterrupt("runner interrupted")
    signal.signal(signal.SIGTERM,interrupted);signal.signal(signal.SIGINT,interrupted)
    main()
