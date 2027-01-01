#!/usr/bin/env python3
"""Actual standard Linux x64/ARM64 PulseAudio build/consumer, no hardware calls."""
import hashlib,json,lzma,os,platform,re,shutil,subprocess,sys,urllib.request,zipfile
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
ARCH="x64"
DEB_ARCH="amd64"
MACHINE="x86_64"
ELF_MACHINE="Advanced Micro Devices X86-64"
MULTIARCH="x86_64-linux-gnu"
LOCK_FILE="pulse-runtime-test.lock.json"
VERSION="0.0.1-linux-pulse-development"

def configure(arch):
    global ARCH,DEB_ARCH,MACHINE,ELF_MACHINE,MULTIARCH,LOCK_FILE,VERSION,COORD,CORE,PREFIX,UBUNTU,PULSE_FILE,PULSE_SIZE,PULSE_SHA
    b.require(arch in ("x64","arm64"),"unsupported audio target")
    if arch=="x64":return
    ARCH="arm64";DEB_ARCH="arm64";MACHINE="aarch64";ELF_MACHINE="AArch64";MULTIARCH="aarch64-linux-gnu"
    LOCK_FILE="pulse-runtime-arm64-test.lock.json"
    header=json.loads(Path(__file__).with_name("pulse-headers-arm64-test.lock.json").read_text())
    PULSE_FILE=header["Filename"];PULSE_SIZE=int(header["Size"]);PULSE_SHA=header["SHA256"]
    UBUNTU="https://ports.ubuntu.com/ubuntu-ports/"
    VERSION="0.0.1-linux-arm64-pulse-development"
    COORD="top.aporia.tinyasr:tinyasr-audio:"+VERSION
    CORE="top.aporia.tinyasr:tinyasr-kmp:0.0.1-linux-arm64-audio-development"
    PREFIX="tinyasr/audio/runtime/linux-arm64/"


def bounded_fetch(url,limit):
    with urllib.request.urlopen(url,timeout=30) as f:
        data=f.read(limit+1)
        b.require(f.geturl()==url and 0<len(data)<=limit,"official metadata/asset bound")
    return data

def decode_index(packed,limit=64*1024*1024):
    # Ubuntu's signed Packages.xz can include a second empty XZ stream.
    # Bound aggregate output and stream count, reject truncation/trailing junk.
    out=bytearray()
    streams=0
    while packed:
        streams+=1
        b.require(streams<=16,"too many signed index streams")
        decoder=lzma.LZMADecompressor(format=lzma.FORMAT_XZ)
        chunk=decoder.decompress(packed,max_length=limit-len(out)+1)
        b.require(decoder.eof and len(chunk)<=limit-len(out),"index expansion bound")
        out.extend(chunk)
        packed=decoder.unused_data
    b.require(streams>0,"empty signed index")
    return bytes(out)

def signed_index(work,suite,component):
    release=work/(suite+".InRelease")
    clear=work/(suite+".Release")
    if not clear.exists():
        release.write_bytes(bounded_fetch(UBUNTU+"dists/"+suite+"/InRelease",1024*1024))
        shared.run("gpgv","--keyring","/usr/share/keyrings/ubuntu-archive-keyring.gpg","--output",clear,release)
    text=clear.read_text()
    b.require("Origin: Ubuntu\n" in text and "Suite: "+suite+"\n" in text and "Codename: noble\n" in text,"wrong signed suite")
    section=text.split("SHA256:\n",1)[1].split("\nSHA512:",1)[0]
    path=component+"/binary-"+DEB_ARCH+"/Packages.xz"
    matches=[l.split() for l in section.splitlines() if l.endswith(" "+path)]
    b.require(len(matches)==1,"missing signed index")
    sha,size,_=matches[0];size=int(size)
    b.require(re.fullmatch(r"[0-9a-f]{64}",sha) and 0<size<=5*1024*1024,"index bound")
    packed=bounded_fetch(UBUNTU+"dists/"+suite+"/"+component+"/binary-"+DEB_ARCH+"/by-hash/SHA256/"+sha,size)
    b.require(len(packed)==size and hashlib.sha256(packed).hexdigest()==sha,"signed index mismatch")
    decoded=decode_index(packed)
    records={}
    for stanza in decoded.decode().split("\n\n"):
        if stanza.startswith("Package: "):
            fields=dict(line.split(": ",1) for line in stanza.splitlines() if ": " in line and not line.startswith(" "))
            records[(fields.get("Package"),fields.get("Version"),fields.get("Architecture"))]=fields
    return records

def pulse_headers(work):
    # Signed exact official dev metadata; this package is only an extracted
    # header source, not installed and its unused GLib development deps are
    # not required by the direct libpulse API compilation.
    records=signed_index(work,"noble-updates","universe")
    want=records.get(("libpulse-dev",PULSE_VERSION,DEB_ARCH),{})
    b.require(want.get("Filename")==PULSE_FILE and int(want.get("Size",0))==PULSE_SIZE and want.get("SHA256")==PULSE_SHA,"signed dev pin unavailable")
    blob=bounded_fetch(UBUNTU+PULSE_FILE,PULSE_SIZE)
    b.require(len(blob)==PULSE_SIZE and hashlib.sha256(blob).hexdigest()==PULSE_SHA,"header archive mismatch")
    deb=work/"pulse-dev.deb";deb.write_bytes(blob)
    headers=work/"pulse-headers";headers.mkdir()
    shared.run("dpkg-deb","-x",deb,headers)
    include=headers/"usr/include"
    b.require((include/"pulse/pulseaudio.h").is_file(),"missing exact PulseAudio headers")
    print("Verified signed Ubuntu private headers",PULSE_VERSION,PULSE_SIZE,PULSE_SHA,flush=True)
    return include

def pulse_runtime(work):
    # Fixed bounded candidate closure. Do not resolve arbitrary new packages,
    # upgrade/replace existing libraries, or privately acquire essential OS
    # libraries. Only missing pinned test-time audio/codec/X11 libs may be
    # extracted. No apt install, scripts, cache writes or product bundling.
    lock=json.loads(Path(__file__).with_name(LOCK_FILE).read_text())
    b.require(sum(int(x["Size"]) for x in lock.values())<=3*1024*1024,"runtime batch bound")
    indices={suite:signed_index(work,suite,"main") for suite in ("noble","noble-updates")}
    for name,pin in lock.items():
        record=indices[pin["suite"]].get((name,pin["Version"],pin["Architecture"]),{})
        b.require(all(record.get(k)==v for k,v in pin.items() if k!="suite"),"signed runtime pin mismatch: "+name)
    baseline={"libc6","libapparmor1","libdbus-1-3","libsystemd0","libx11-data"}
    resolved={};dirs=[];roots={};missing=[]
    def installed(name):
        proc=subprocess.run(["dpkg-query","-W","-f=${Version}\t${Architecture}\t${Status}",name],capture_output=True,text=True)
        if proc.returncode:return None
        fields=proc.stdout.split("\t")
        b.require(len(fields)==3 and fields[1] in (DEB_ARCH,"all") and fields[2]=="install ok installed","unexpected installed package state: "+name)
        return fields[0]
    def resolve(name,op=None,version=None):
        if name in resolved:
            current=resolved[name]
        else:
            current=installed(name)
            if current is None:
                b.require(name in lock and name not in baseline,"unavailable baseline/runtime dependency: "+name)
                p=lock[name];current=p["Version"];missing.append(name)
                resolved[name]=current
                for field in p.get("Depends","").split(","):
                    # Exact reviewed dependencies in the pinned closure are
                    # simple conjuncts. Refuse new syntax/alternatives.
                    match=re.fullmatch(r"\s*([a-z0-9][a-z0-9+.-]*)(?: \((>=|=|<=|>>|<<) ([^)]+)\))?\s*",field)
                    b.require(match is not None,"unsupported runtime dependency")
                    resolve(*match.groups())
            resolved[name]=current
        if op is not None:
            shared.run("dpkg","--compare-versions",current,op,version)
    resolve("libpulse0","=",PULSE_VERSION)
    for name in missing:
        pin=lock[name];size=int(pin["Size"])
        blob=bounded_fetch(UBUNTU+pin["Filename"],size)
        b.require(len(blob)==size and hashlib.sha256(blob).hexdigest()==pin["SHA256"],"runtime package mismatch: "+name)
        deb=work/(name+".deb");deb.write_bytes(blob)
        root=work/("runtime-"+name);root.mkdir();shared.run("dpkg-deb","-x",deb,root)
        base=root/"usr/lib"/MULTIARCH
        b.require(base.is_dir() and not base.is_symlink(),"missing private library directory")
        dirs.append(base);roots[name]=root
        pulse=base/"pulseaudio"
        if pulse.is_dir() and not pulse.is_symlink():dirs.append(pulse)
        print("Verified isolated test runtime",name,pin["Version"],size,pin["SHA256"],flush=True)
    if "libpulse0" in roots:
        root=roots["libpulse0"];lib=(root/"usr/lib"/MULTIARCH/"libpulse.so.0").resolve(strict=True)
        b.require(lib.is_relative_to(root) and lib.is_file(),"private PulseAudio library escape")
    else:
        lib=(Path("/usr/lib")/MULTIARCH/"libpulse.so.0").resolve(strict=True)
        b.require(lib.parent==Path("/usr/lib")/MULTIARCH and lib.is_file() and lib.stat().st_uid==0 and not lib.stat().st_mode&0o022,"unsafe system PulseAudio library")
    b.require("Library soname: [libpulse.so.0]" in shared.run("readelf","-d",lib,capture=True),"wrong PulseAudio SONAME")
    print("Private test-only runtime closure",len(missing),"packages",sum(int(lock[x]["Size"]) for x in missing),"bytes",flush=True)
    return lib,dirs


def audio_native(work):
    # No apt/system install, no ambient dlopen fallback.
    pulse,dirs=pulse_runtime(work)
    include=pulse_headers(work)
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
               "-Wl,-soname,"+LIB,*["-Wl,-rpath-link,"+str(d) for d in dirs],pulse,"-lm","-ldl","-o",lib)
    hdr=shared.run("readelf","-h",lib,capture=True)
    b.require("ELF64" in hdr and ELF_MACHINE in hdr and re.search(r"Type:\s+DYN",hdr),"wrong audio ELF")
    actual={line.split()[-1] for line in shared.run("nm","-D","--defined-only",lib,capture=True).splitlines() if len(line.split())>=3}
    b.require(actual=={JNI+x for x in METHODS},"unexpected audio exports")
    dynamic=shared.run("readelf","-d",lib,capture=True)
    needed=set(re.findall(r"\(NEEDED\).*?\[(.*?)\]",dynamic))
    expected={"libpulse.so.0","libc.so.6","libm.so.6","libdl.so.2","libpthread.so.0","libgcc_s.so.1"}
    if ARCH=="arm64":expected.add("ld-linux-aarch64.so.1")
    print("Audio direct dependency basenames",sorted(needed),flush=True)
    b.require("libpulse.so.0" in needed and needed<=expected and "(RPATH)" not in dynamic and "(RUNPATH)" not in dynamic,"unexpected audio dependencies")
    versions=sorted(set(re.findall(r"GLIBC_\d+(?:\.\d+)+",shared.run("readelf","--version-info",lib,capture=True))),key=lambda x:tuple(map(int,x[6:].split("."))))
    print("LINUX AUDIO ELF DEVELOPMENT",json.dumps({"library":b.identity(lib),"needed":sorted(needed),"glibc":versions,"exports":len(actual)},sort_keys=True),flush=True)
    return lib,src,dirs

def stage_audio(work,lib,src,env):
    project=work/"audio-producer";module=project/"tinyasr-audio"
    for frag in ("src","src@jvm","src@desktopMac"):
        for f in (ROOT/"tinyasr-audio"/frag).rglob("*.kt"):
            dest=module/("src" if frag in ("src","src@desktopMac") else "src@jvm")/f.relative_to(ROOT/"tinyasr-audio"/frag)
            b.require(not dest.exists(),"duplicate audio source")
            dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(f,dest)
    runtime=module/"resources@jvm"/PREFIX;runtime.mkdir(parents=True)
    shutil.copyfile(lib,runtime/LIB)
    (runtime/"manifest.txt").write_text(f"format=1\nplatform=linux-{ARCH}\nabi=1\nsize={lib.stat().st_size}\nsha256={b.digest(lib)}\n",encoding="ascii")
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
    version: {VERSION}
""")
    (project/"project.yaml").write_text("modules: [tinyasr-audio]\n");shared.copy_wrapper(project)
    shared.run(*shared.cli(project,env,"publish","mavenLocal","-m","tinyasr-audio","--build-dir="+str(work/"audio-build")),cwd=project,env=env)
    jar=work/"maven/top/aporia/tinyasr/tinyasr-audio-jvm"/VERSION/("tinyasr-audio-jvm-"+VERSION+".jar")
    with zipfile.ZipFile(jar) as z:
        entries=z.namelist()
        b.require(len(entries)==len(set(entries)) and {x for x in entries if x.startswith("tinyasr/audio/runtime/") and not x.endswith("/")}=={PREFIX+LIB,PREFIX+"manifest.txt"},"wrong audio resources")
        b.require(z.read(PREFIX+LIB)==lib.read_bytes() and z.read(PREFIX+"manifest.txt")== (runtime/"manifest.txt").read_bytes(),"audio leaf differs")
    print("LINUX AUDIO PRIVATE JAR",b.identity(jar),flush=True)
    return jar

def main():
    configure(sys.argv[2] if len(sys.argv)>2 else "x64")
    b.require(platform.system()=="Linux" and platform.machine()==MACHINE,"wrong Linux host")
    work=Path(sys.argv[1]).resolve();work.mkdir();env=ci.env_for(work,"linux-"+ARCH+"-audio")
    ci.preflight("common-jvm",env)
    audio,src,dirs=audio_native(work)
    checkout=work/"source";ci.fetch_source(checkout)
    lib,digest,key=shared.build_native(work,checkout,ARCH)
    shared.stage(work,lib,digest,key,env,ARCH,coordinate=CORE)
    jar=stage_audio(work,audio,src,env)
    consumer=work/"consumer"
    (consumer/"app/src").mkdir(parents=True);shared.copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    (consumer/"app/module.yaml").write_text((ROOT/"spikes/alpha1-local-maven/jvm-consumer.module.yaml").read_text().replace("top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1",COORD))
    shutil.copyfile(Path(__file__).with_name("Main.kt"),consumer/"app/src/Main.kt")
    # Test environment only: absolute official private library dirs;
    # no product RPATH or loader fallback. Never ship these runtime packages.
    # Runner image can carry ambient LD_ settings. Remove them in the
    # explicit child environment (never mutate the runner/global JVM).
    env={k:v for k,v in env.items() if not k.startswith("LD_")}
    if dirs: env["LD_LIBRARY_PATH"]=os.pathsep.join(str(d) for d in dirs)
    if ARCH=="arm64":
        negative=work/"negative-extraction";negative.mkdir(mode=0o700)
        env["TINYASR_AUDIO_EXPECT_ARCH"]="arm64";env["TINYASR_AUDIO_TEST_TMP"]=str(negative)
    # Own freshly built ELF only; trace dependency resolution without
    # calling JNI, constructors or any capture/device API.
    trace=shared.run("/usr/bin/ldd",audio,env=env,capture=True)
    b.require("not found" not in trace,"unresolved audio runtime dependency")
    mapped={}
    for line in trace.splitlines():
        match=re.match(r"\s*(\S+) => (\S+) \(0x[0-9a-f]+\)",line)
        if match:
            soname,path=match.groups();real=Path(path).resolve(strict=True)
            private=any(real.is_relative_to(d.parent.parent.parent) for d in dirs)
            system=real.is_relative_to(Path("/usr/lib").resolve()) or real.is_relative_to(Path("/lib").resolve())
            b.require(private or system,"unexpected dependency resolution")
            mapped[soname]="private" if private else "system"
    b.require(mapped.get("libpulse.so.0")==("private" if any((d/"libpulse.so.0").exists() for d in dirs) else "system"),"wrong PulseAudio runtime resolution")
    print("LINUX AUDIO DEPENDENCY TRACE",json.dumps(mapped,sort_keys=True),flush=True)
    output=shared.run(*shared.cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),cwd=consumer,env=env,capture=True)
    print(output)
    b.require("PASS source-free Linux PulseAudio public gates; no device" in output and "PASS packaged same-codeSource audio JNI ABI1 and stale token; no device" in output,"missing actual receipts")
    if ARCH=="arm64":b.require("PASS ARM64 audio opposite ELF architecture rejected by extraction; no load" in output,"wrong architecture receipt missing")

if __name__=="__main__":main()
