#!/usr/bin/env python3
"""Actual standard Linux x64 PulseAudio build/consumer, no hardware calls."""
import hashlib,json,lzma,os,platform,re,shutil,sys,urllib.request,zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"spikes/linux-x64-jvm"))
import run as shared
b,ci=shared.b,shared.ci
DESKTOP=ROOT/"tinyasr-audio/desktop"
COORD="top.aporia.tinyasr:tinyasr-audio:0.0.1-linux-pulse-development"
CORE="top.aporia.tinyasr:tinyasr-kmp:0.0.1-linux-audio-development"
PREFIX="tinyasr/audio/runtime/linux-x64/"
LIB="libtinyasr-linux-capture.so"
METHODS="version prepare start read status seal abort close".split()
JNI="Java_top_aporia_tinyasr_audio_MacJniBindings_"

def source(work):
    lock=json.loads((DESKTOP/"miniaudio-candidate.lock.json").read_text())
    dest=work/"miniaudio";dest.mkdir()
    for name,want in lock["files"].items():
        url="https://raw.githubusercontent.com/mackron/miniaudio/"+lock["commit"]+"/"+name
        with urllib.request.urlopen(url,timeout=30) as f:
            data=f.read(want["size"]+1)
            b.require(f.geturl()==url and len(data)==want["size"] and hashlib.sha256(data).hexdigest()==want["sha256"],"miniaudio pin mismatch")
        (dest/name).write_bytes(data)
    shared.run(sys.executable,DESKTOP/"verify-miniaudio.py",dest)
    return dest

PULSE_VERSION="1:16.1+dfsg1-2ubuntu10.1"
PULSE_FILE="pool/universe/p/pulseaudio/libpulse-dev_16.1+dfsg1-2ubuntu10.1_amd64.deb"
PULSE_SIZE=75576
PULSE_SHA="8a42a80e8ff4d99995998df809809a8d7f51a1d432abe15f739f4f64b950e57b"
UBUNTU="https://archive.ubuntu.com/ubuntu/"

def bounded_fetch(url,limit):
    with urllib.request.urlopen(url,timeout=30) as f:
        data=f.read(limit+1)
        b.require(f.geturl()==url and 0<len(data)<=limit,"official metadata/asset bound")
    return data

def pulse_headers(work):
    installed=shared.run("dpkg-query","-W","-f=${Version} ${Status}","libpulse0:amd64",capture=True)
    b.require(installed==PULSE_VERSION+" install ok installed","matching system libpulse0 unavailable")
    lib=Path("/usr/lib/x86_64-linux-gnu/libpulse.so.0").resolve(strict=True)
    b.require(lib.parent==Path("/usr/lib/x86_64-linux-gnu") and lib.is_file() and
              lib.stat().st_uid==0 and not lib.stat().st_mode&0o022,"unsafe system PulseAudio library")
    b.require("Library soname: [libpulse.so.0]" in shared.run("readelf","-d",lib,capture=True),"wrong system PulseAudio SONAME")
    # Authenticate live signed Ubuntu repository metadata with the existing
    # image archive keyring before fetching the pre-pinned small header package.
    release=work/"InRelease";release.write_bytes(bounded_fetch(UBUNTU+"dists/noble-updates/InRelease",1024*1024))
    clear=work/"Release"
    shared.run("gpgv","--keyring","/usr/share/keyrings/ubuntu-archive-keyring.gpg","--output",clear,release)
    text=clear.read_text()
    b.require("Origin: Ubuntu\n" in text and "Suite: noble-updates\n" in text and "Codename: noble\n" in text,"wrong signed suite")
    section=text.split("SHA256:\n",1)[1].split("\nSHA512:",1)[0]
    matches=[l.split() for l in section.splitlines() if l.endswith(" universe/binary-amd64/Packages.xz")]
    b.require(len(matches)==1,"missing signed universe index")
    sha,size,_=matches[0];size=int(size)
    b.require(re.fullmatch(r"[0-9a-f]{64}",sha) and 0<size<=5*1024*1024,"index bound")
    packed=bounded_fetch(UBUNTU+"dists/noble-updates/universe/binary-amd64/by-hash/SHA256/"+sha,size)
    b.require(len(packed)==size and hashlib.sha256(packed).hexdigest()==sha,"signed index mismatch")
    decoder=lzma.LZMADecompressor();decoded=decoder.decompress(packed,max_length=32*1024*1024+1)
    b.require(decoder.eof and not decoder.unused_data and len(decoded)<=32*1024*1024,"index expansion bound")
    records=[]
    for stanza in decoded.decode().split("\n\n"):
        if stanza.startswith("Package: libpulse-dev\n"):
            fields=dict(line.split(": ",1) for line in stanza.splitlines() if ": " in line and not line.startswith(" "))
            if fields.get("Version")==PULSE_VERSION and fields.get("Architecture")=="amd64":records.append(fields)
    b.require(len(records)==1 and records[0]["Filename"]==PULSE_FILE and int(records[0]["Size"])==PULSE_SIZE and records[0]["SHA256"]==PULSE_SHA,"signed dev pin unavailable")
    blob=bounded_fetch(UBUNTU+PULSE_FILE,PULSE_SIZE)
    b.require(len(blob)==PULSE_SIZE and hashlib.sha256(blob).hexdigest()==PULSE_SHA,"header archive mismatch")
    deb=work/"pulse-dev.deb";deb.write_bytes(blob)
    headers=work/"pulse-headers";headers.mkdir()
    shared.run("dpkg-deb","-x",deb,headers)
    include=headers/"usr/include"
    b.require((include/"pulse/pulseaudio.h").is_file(),"missing exact PulseAudio headers")
    print("Verified matching preinstalled libpulse0 + signed Ubuntu private headers",PULSE_VERSION,PULSE_SIZE,PULSE_SHA,flush=True)
    return include,lib

def audio_native(work):
    # No apt/system install, no ambient dlopen fallback.
    include,pulse=pulse_headers(work)
    src=source(work);c=DESKTOP/"c";jdk=Path(os.environ["JAVA_HOME"])
    cc=["cc","-std=c11","-D_DEFAULT_SOURCE","-O2","-fPIC","-fvisibility=hidden","-pthread","-I"+str(c),"-I"+str(include)]
    # Existing no-device ring/owner tests use only synthetic callbacks.
    shared.run(*cc,"-DTC_TEST_READ_BARRIER","-Wall","-Wextra","-Werror",c/"capture_bridge.c",c/"test_capture.c","-lm","-o",work/"ring-test")
    shared.run(work/"ring-test")
    shared.run(*cc,"-Wall","-Wextra","-Werror",c/"capture_bridge.c",c/"mac_capture.c",c/"test_mac_capture.c","-lm","-o",work/"owner-test")
    shared.run(work/"owner-test")
    flags=["-DMA_ENABLE_ONLY_SPECIFIC_BACKENDS","-DMA_ENABLE_PULSEAUDIO","-DMA_NO_NULL","-DMA_NO_RUNTIME_LINKING",
           "-DMA_NO_DECODING","-DMA_NO_ENCODING","-DMA_NO_ENGINE","-DMA_NO_RESOURCE_MANAGER","-DMA_NO_NODE_GRAPH","-DMA_NO_GENERATION","-I"+str(src)]
    aliases=["-DJava_top_aporia_tinyasr_audio_proposal_MacJni_"+x+"="+JNI+x for x in METHODS]
    export=work/"audio.map";export.write_text("{ global: "+"; ".join(JNI+x for x in METHODS)+"; local: *; };\n")
    lib=work/LIB
    shared.run(*cc,*flags,*aliases,"-I"+str(jdk/"include"),"-I"+str(jdk/"include/linux"),
               "-shared",c/"capture_bridge.c",c/"mac_capture.c",c/"linux_pulse.c",src/"miniaudio.c",
               DESKTOP/"jni/mac_capture_jni.c","-Wl,--no-undefined","-Wl,--version-script="+str(export),
               "-Wl,-soname,"+LIB,pulse,"-lm","-ldl","-o",lib)
    hdr=shared.run("readelf","-h",lib,capture=True)
    b.require("ELF64" in hdr and "Advanced Micro Devices X86-64" in hdr and re.search(r"Type:\s+DYN",hdr),"wrong audio ELF")
    actual={line.split()[-1] for line in shared.run("nm","-D","--defined-only",lib,capture=True).splitlines() if len(line.split())>=3}
    b.require(actual=={JNI+x for x in METHODS},"unexpected audio exports")
    dynamic=shared.run("readelf","-d",lib,capture=True)
    needed=set(re.findall(r"\(NEEDED\).*?\[(.*?)\]",dynamic))
    b.require("libpulse.so.0" in needed and needed<={"libpulse.so.0","libc.so.6","libm.so.6","libdl.so.2","libpthread.so.0","libgcc_s.so.1"} and "(RPATH)" not in dynamic and "(RUNPATH)" not in dynamic,"unexpected audio dependencies")
    versions=sorted(set(re.findall(r"GLIBC_\d+(?:\.\d+)+",shared.run("readelf","--version-info",lib,capture=True))),key=lambda x:tuple(map(int,x[6:].split("."))))
    print("LINUX AUDIO ELF DEVELOPMENT",json.dumps({"library":b.identity(lib),"needed":sorted(needed),"glibc":versions,"exports":len(actual)},sort_keys=True),flush=True)
    return lib,src

def stage_audio(work,lib,src,env):
    project=work/"audio-producer";module=project/"tinyasr-audio"
    for frag in ("src","src@jvm","src@desktopMac"):
        for f in (ROOT/"tinyasr-audio"/frag).rglob("*.kt"):
            dest=module/("src" if frag in ("src","src@desktopMac") else "src@jvm")/f.relative_to(ROOT/"tinyasr-audio"/frag)
            b.require(not dest.exists(),"duplicate audio source")
            dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(f,dest)
    runtime=module/"resources@jvm"/PREFIX;runtime.mkdir(parents=True)
    shutil.copyfile(lib,runtime/LIB)
    (runtime/"manifest.txt").write_text(f"format=1\nplatform=linux-x64\nabi=1\nsize={lib.stat().st_size}\nsha256={b.digest(lib)}\n",encoding="ascii")
    license=module/"resources@jvm/META-INF";license.mkdir()
    shutil.copyfile(ROOT/"LICENSE",license/"tinyasr-audio-LICENSE.txt")
    shutil.copyfile(src/"LICENSE",license/"tinyasr-audio-miniaudio-LICENSE.txt")
    (license/"tinyasr-audio-NOTICE.txt").write_text("miniaudio 0.11.26, MIT-0; standalone LICENSE Copyright 2025 David Reid; header MIT-0 Copyright 2026 David Reid.\n")
    (module/"module.yaml").write_text(f"""product:
  type: kmp/lib
  platforms: [jvm]
repositories:
  - url: mavenLocal
    publish: true
dependencies:
  - {CORE}: exported
  - org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2: exported
settings:
  kotlin:
    version: 2.5.0
  jvm:
    jdk:
      version: 21
      selectionMode: javaHome
    release: 21
  publishing:
    enabled: true
    group: top.aporia.tinyasr
    version: 0.0.1-linux-pulse-development
""")
    (project/"project.yaml").write_text("modules: [tinyasr-audio]\n");shared.copy_wrapper(project)
    shared.run(*shared.cli(project,env,"publish","mavenLocal","-m","tinyasr-audio","--build-dir="+str(work/"audio-build")),cwd=project,env=env)
    jar=work/"maven/top/aporia/tinyasr/tinyasr-audio-jvm/0.0.1-linux-pulse-development/tinyasr-audio-jvm-0.0.1-linux-pulse-development.jar"
    with zipfile.ZipFile(jar) as z:
        entries=z.namelist()
        b.require(len(entries)==len(set(entries)) and {x for x in entries if x.startswith("tinyasr/audio/runtime/") and not x.endswith("/")}=={PREFIX+LIB,PREFIX+"manifest.txt"},"wrong audio resources")
        b.require(z.read(PREFIX+LIB)==lib.read_bytes() and z.read(PREFIX+"manifest.txt")== (runtime/"manifest.txt").read_bytes(),"audio leaf differs")
    print("LINUX AUDIO PRIVATE JAR",b.identity(jar),flush=True)

def main():
    b.require(platform.system()=="Linux" and platform.machine()=="x86_64","wrong Linux host")
    work=Path(sys.argv[1]).resolve();work.mkdir();env=ci.env_for(work,"linux-x64-audio")
    ci.preflight("common-jvm",env)
    audio,src=audio_native(work)
    checkout=work/"source";ci.fetch_source(checkout)
    lib,digest,key=shared.build_native(work,checkout,"x64")
    shared.stage(work,lib,digest,key,env,"x64",coordinate=CORE)
    stage_audio(work,audio,src,env)
    consumer=work/"consumer"
    (consumer/"app/src").mkdir(parents=True);shared.copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    (consumer/"app/module.yaml").write_text((ROOT/"spikes/alpha1-local-maven/jvm-consumer.module.yaml").read_text().replace("top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1",COORD))
    shutil.copyfile(Path(__file__).with_name("Main.kt"),consumer/"app/src/Main.kt")
    output=shared.run(*shared.cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),cwd=consumer,env=env,capture=True)
    print(output)
    b.require("PASS source-free Linux PulseAudio public gates; no device" in output and "PASS packaged same-codeSource audio JNI ABI1 and stale token; no device" in output,"missing actual receipts")

if __name__=="__main__":main()
