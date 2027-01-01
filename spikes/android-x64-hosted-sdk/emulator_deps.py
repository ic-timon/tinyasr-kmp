"""Version admission for the verified emulator, optional known test-only libs."""
import importlib.util
import json
import os
import re
import subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
SO={
    "libpulse.so.0":"libpulse0","libX11.so.6":"libx11-6",
    "libX11-xcb.so.1":"libx11-xcb1","libxcb.so.1":"libxcb1",
    "libXau.so.6":"libxau6","libXdmcp.so.6":"libxdmcp6",
    "libasyncns.so.0":"libasyncns0","libbsd.so.0":"libbsd0",
    "libFLAC.so.12":"libflac12t64","libmd.so.0":"libmd0",
    "libmp3lame.so.0":"libmp3lame0","libmpg123.so.0":"libmpg123-0t64",
    "libogg.so.0":"libogg0","libopus.so.0":"libopus0","libsndfile.so.1":"libsndfile1",
    "libvorbis.so.0":"libvorbis0a","libvorbisenc.so.2":"libvorbisenc2",
}


def require(ok,why):
    if not ok:raise ValueError(why)


def known_private_runtime(work,needed):
    """Only already reviewed Ubuntu x64 fixed test runtime pins, no apt/install."""
    require(needed and needed<=SO.keys(),"unreviewed emulator runtime SONAME")
    path=ROOT/"spikes/linux-x64-audio/run.py"
    spec=importlib.util.spec_from_file_location("prior_pulse_runtime",path)
    audio=importlib.util.module_from_spec(spec);spec.loader.exec_module(audio)
    lock=json.loads((path.parent/"pulse-runtime-test.lock.json").read_text())
    indices={suite:audio.signed_index(work,suite,"main") for suite in ("noble","noble-updates")}
    for name,pin in lock.items():
        record=indices[pin["suite"]].get((name,pin["Version"],pin["Architecture"]),{})
        require(all(record.get(k)==v for k,v in pin.items() if k!="suite"),"known signed runtime pin differs")
    resolved={};missing=[]
    def resolve(name,op=None,version=None):
        if name not in resolved:
            p=subprocess.run(["/usr/bin/dpkg-query","-W","-f=${Version}\\t${Architecture}\\t${Status}",name],
                             capture_output=True,text=True)
            if p.returncode==0:
                fields=p.stdout.split("\t")
                require(len(fields)==3 and fields[1] in ("amd64","all") and fields[2]=="install ok installed","installed runtime package state")
                resolved[name]=fields[0]
            else:
                require(name in lock,"unapproved missing runtime dependency "+name)
                pin=lock[name];resolved[name]=pin["Version"];missing.append(name)
                for field in pin.get("Depends","").split(","):
                    match=re.fullmatch(r"\s*([a-z0-9][a-z0-9+.-]*)(?: \((>=|=|<=|>>|<<) ([^)]+)\))?\s*",field)
                    require(match is not None,"unsupported known dependency syntax")
                    resolve(*match.groups())
        if op is not None:
            subprocess.run(["/usr/bin/dpkg","--compare-versions",resolved[name],op,version],check=True)
    for name in sorted(needed):resolve(SO[name])
    require(sum(int(lock[n]["Size"]) for n in missing)<=3*1024*1024,"known dependency batch bound")
    dirs=[]
    for name in missing:
        pin=lock[name];size=int(pin["Size"])
        blob=audio.bounded_fetch(audio.UBUNTU+pin["Filename"],size)
        import hashlib
        require(len(blob)==size and hashlib.sha256(blob).hexdigest()==pin["SHA256"],"runtime archive pin differs")
        deb=work/(name+".deb");deb.write_bytes(blob)
        out=work/name;out.mkdir()
        subprocess.run(["/usr/bin/dpkg-deb","-x",str(deb),str(out)],check=True)
        deb.unlink()
        lib=out/"usr/lib/x86_64-linux-gnu"
        require(lib.is_dir() and not lib.is_symlink(),"private runtime directory missing")
        dirs.append(lib)
        if (lib/"pulseaudio").is_dir():dirs.append(lib/"pulseaudio")
        print("Verified previously reviewed test-only runtime",name,pin["Version"],size,pin["SHA256"],flush=True)
    require(dirs,"missing SONAME but no absent known package to extract")
    return dirs


def missing_sonames(text):
    pattern=r"(lib[A-Za-z0-9_.+-]+\.so(?:\.[0-9]+)*)"
    direct=re.findall(pattern+r"\s*=>\s*not found",text)
    loader=re.findall(r"error while loading shared libraries:\s*"+pattern+r":",text)
    return set(direct+loader)


def version_gate(work,sdk):
    binary=sdk/"emulator/emulator"
    require(binary.is_file() and not binary.is_symlink(),"verified emulator executable missing")
    home=work/"emulator-probe-home";home.mkdir(mode=0o700)
    env={"PATH":"/usr/bin:/bin:/usr/sbin:/sbin","HOME":str(home),
         "ANDROID_HOME":str(sdk),"ANDROID_SDK_ROOT":str(sdk),
         "ANDROID_USER_HOME":str(home),"ANDROID_EMULATOR_HOME":str(home),
         "ANDROID_AVD_HOME":str(home/"avd"),"TMPDIR":str(home),"QT_QPA_PLATFORM":"offscreen","LC_ALL":"C"}
    hdr=subprocess.check_output(["/usr/bin/readelf","-h",str(binary)],text=True,env=env)
    require("ELF64" in hdr and "Advanced Micro Devices X86-64" in hdr,"unexpected emulator ELF")
    deps=subprocess.check_output(["/usr/bin/readelf","-d",str(binary)],text=True,env=env)
    needed=sorted(set(re.findall(r"\(NEEDED\).*?\[(lib[A-Za-z0-9_.+-]+)\]",deps)))
    print("Verified emulator launcher direct ELF SONAMEs",needed,flush=True)
    def probe(child_env):
        result=subprocess.run([str(binary),"-version"],env=child_env,text=True,
                              stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=30)
        if result.returncode==0:
            require(re.search(r"Android emulator version 37\.3\.10(?:\.0)?(?:\s|$)",result.stdout) is not None,
                    "actual emulator version mismatch")
            print("PASS verified emulator executable 37.3.10 -version",flush=True)
            return True,set()
        missing=missing_sonames(result.stdout)
        # Actual launcher is official checksum-verified ELF. ldd is
        # inspection of that verified file only, not arbitrary execution.
        ldd=subprocess.run(["/usr/bin/ldd",str(binary)],env=child_env,text=True,
                           stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=20)
        unresolved=missing_sonames(ldd.stdout)
        print("Emulator version exit",result.returncode,
              "loader SONAMEs",sorted(missing),"ldd unresolved",sorted(unresolved),flush=True)
        if not missing and not unresolved:
            print("Emulator version failure category: non-SONAME executable/runtime error (no raw paths)",flush=True)
        return False,missing|unresolved
    ok,names=probe(env)
    if ok:return []
    require(names and names<=SO.keys(),"BLOCKED emulator version/runtime dependency not within reviewed exact test closure")
    deps_dir=work/"emulator-private-runtime";deps_dir.mkdir()
    dirs=known_private_runtime(deps_dir,names)
    child=dict(env,LD_LIBRARY_PATH=":".join(map(str,dirs)))
    ok,_=probe(child)
    require(ok,"BLOCKED emulator version still unavailable after exact private test library closure")
    return dirs
