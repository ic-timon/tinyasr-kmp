#!/usr/bin/env python3
"""Host/official metadata admission before any large Android acquisition."""
import fcntl
import json
import os
import platform
import re
import shutil
import subprocess
import sys
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
BASE="https://dl.google.com/android/repository/"
MAIN=BASE+"repository2-3.xml"
IMAGE=BASE+"sys-img/android/sys-img2-3.xml"
PACKAGES=(
    ("ndk;28.2.13676358",(28,2,13676358),MAIN,BASE,"android-ndk-r28c-linux.zip",722261334,"a7b54a5de87fecd125a17d54f73c446199e72a64"),
    ("emulator",(37,3,10),MAIN,BASE,"emulator-linux_x64-16970787.zip",350068887,"5f7314368fc6c05c937f6991bb4106214dc389e7"),
    ("system-images;android-36;default;x86_64",(2,),IMAGE,BASE+"sys-img/android/","x86_64-36_r02.zip",844217077,"829c076e8ff448a336097ae25a355b495ba36e2c"),
)
TOTAL=sum(p[-2] for p in PACKAGES)
MIN_FREE=12*1024**3


def require(ok,reason):
    if not ok:raise ValueError(reason)


def host():
    require(os.environ.get("GITHUB_ACTIONS")=="true" and platform.system()=="Linux" and platform.machine()=="x86_64",
            "BLOCKED standard hosted Linux x64 required")
    runner=Path(os.environ["RUNNER_TEMP"]).resolve(strict=True)
    require(shutil.disk_usage(runner).free>=MIN_FREE,"BLOCKED insufficient scratch disk before approved large acquisition")
    print("Host",platform.machine(),platform.release(),"free scratch bytes",shutil.disk_usage(runner).free,flush=True)
    # Existing kernel acceleration must already be accessible; no chmod,
    # udev, groups, sudo, or software emulation fallback.
    try:
        fd=os.open("/dev/kvm",os.O_RDWR|os.O_CLOEXEC)
        try:version=fcntl.ioctl(fd,0xAE00,0) # KVM_GET_API_VERSION
        finally:os.close(fd)
    except OSError as err:
        raise ValueError("BLOCKED existing /dev/kvm unavailable to runner: "+type(err).__name__) from None
    require(version==12,"BLOCKED unexpected KVM API")
    print("PASS existing KVM API12 accessible, no permission change",flush=True)
    gradle=shutil.which("gradle")
    require(gradle is not None,"BLOCKED preinstalled Gradle unavailable")
    # Private home/cache even for the version query.
    home=runner/"tinyasr-gradle-preflight"
    home.mkdir(mode=0o700)
    env=dict(os.environ,HOME=str(home),GRADLE_USER_HOME=str(home/"gradle"))
    output=subprocess.check_output([gradle,"--version"],env=env,text=True,stderr=subprocess.STDOUT)
    versions=re.findall(r"(?m)^Gradle ([^\s]+)$",output)
    print("Installed Gradle",versions,flush=True)
    require(versions==["9.8.0"],"BLOCKED exact preinstalled Gradle 9.8.0 unavailable; no new toolchain acquisition")
    sdk=Path(os.environ["ANDROID_HOME"]).resolve(strict=True)
    for path in (sdk/"platforms/android-36/android.jar",sdk/"build-tools/36.0.0/aapt2",
                 sdk/"build-tools/36.0.0/zipalign",sdk/"build-tools/36.0.0/apksigner",sdk/"platform-tools/adb"):
        require(path.is_file(),"BLOCKED required existing SDK36 tools unavailable")
    props=(sdk/"build-tools/36.0.0/source.properties").read_text()
    require(re.search(r"(?m)^Pkg.Revision\s*=\s*36\.0\.0\s*$",props),"BLOCKED SDK build-tools pin mismatch")
    require(re.search(r"(?m)^AndroidVersion.ApiLevel\s*=\s*36\s*$",(sdk/"platforms/android-36/source.properties").read_text()),
            "BLOCKED platform API36 pin mismatch")
    print("PASS existing SDK API36/build-tools36.0.0; private copy only",flush=True)
    return sdk,Path(gradle)


def metadata(url):
    require(url in (MAIN,IMAGE),"unexpected metadata source")
    with urllib.request.urlopen(url,timeout=60) as response:
        require(response.geturl()==url,"metadata redirect refused")
        raw=response.read(32*1024*1024+1)
    require(len(raw)<=32*1024*1024,"metadata size exceeds bound")
    # No DTD/entity processing from remote XML.
    require(b"<!DOCTYPE" not in raw and b"<!ENTITY" not in raw,"unsafe metadata")
    tree=ET.fromstring(raw)
    for node in tree.iter():node.tag=node.tag.rsplit("}",1)[-1]
    return tree


def checked_packages():
    trees={url:metadata(url) for url in (MAIN,IMAGE)}
    result=[]
    for path,revision,xml,base,filename,size,sha1 in PACKAGES:
        records=[node for node in trees[xml].iter("remotePackage") if node.get("path")==path]
        matches=[]
        for node in records:
            ver=node.find("revision")
            if ver is None:continue
            actual=tuple(int(ver.findtext(key,"0")) for key in ("major","minor","micro"))
            padded=revision+(0,)*(3-len(revision))
            channel=node.find("channelRef")
            if actual!=padded or ver.find("preview") is not None or (channel is not None and channel.get("ref")!="channel-0"):
                continue
            for archive in node.findall("archives/archive"):
                if archive.findtext("host-os") not in (None,"linux"):continue
                if archive.findtext("host-bits") not in (None,"64"):continue
                complete=archive.find("complete")
                if complete is None or complete.findtext("url")!=filename:continue
                hashes={c.get("type","sha1"):(c.text or "").strip() for c in complete.findall("checksum")}
                if complete.findtext("size")!=str(size) or hashes.get("sha1")!=sha1:continue
                matches.append({"package":path,"revision":".".join(map(str,revision)),"url":base+filename,
                                "size":size,"sha1":sha1,**({"sha256":hashes["sha256"]} if "sha256" in hashes else {})})
        require(len(matches)==1,"BLOCKED exact stable official metadata not found: "+path)
        result.append(matches[0])
    require(sum(x["size"] for x in result)==TOTAL,"approved aggregate size differs")
    print("PASS exact stable Google metadata (no archive fetched):",json.dumps(result,sort_keys=True),flush=True)
    return result


if __name__=="__main__":
    host()
    checked_packages()
