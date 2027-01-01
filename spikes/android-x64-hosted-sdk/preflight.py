#!/usr/bin/env python3
"""Host/official metadata admission before any large Android acquisition."""
import contextlib
import fcntl
import grp
import json
import hashlib
import tomllib
import os
import platform
import re
import shutil
import signal
import stat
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
GRADLE_URL="https://services.gradle.org/distributions/gradle-9.8.0-bin.zip"
GRADLE_SHA="bafd5ce9cfaea0fbccfdc8439a1ac42fbd4cd9c89dc9a988228d8a2639a58e6c"
GRADLE_SIZE=151611662
RUST_CHANNEL="https://static.rust-lang.org/dist/2026-08-20/channel-rust-1.98.0.toml"
RUST_TARGET="x86_64-linux-android"
MIN_FREE=12*1024**3


def require(ok,reason):
    if not ok:raise ValueError(reason)


DEVICE="/dev/kvm"
BASE_ACL="user::rw-\ngroup::rw-\nother::---"


def runner_root():
    require(os.environ.get("GITHUB_ACTIONS")=="true" and
            os.environ.get("GITHUB_REPOSITORY")=="ic-timon/tinyasr-kmp" and
            os.environ.get("RUNNER_ENVIRONMENT")=="github-hosted" and
            os.environ.get("RUNNER_OS")=="Linux" and os.environ.get("RUNNER_ARCH")=="X64" and
            platform.system()=="Linux" and platform.machine()=="x86_64",
            "BLOCKED exact standard public hosted Linux x64 runner required")
    os_release=Path("/etc/os-release").read_text()
    require(re.search(r'(?m)^ID=ubuntu$',os_release) and
            re.search(r'(?m)^VERSION_ID="?24\.04"?$',os_release),"BLOCKED Ubuntu24.04 required")
    uid=os.getuid()
    require(uid!=0 and os.geteuid()==uid,"BLOCKED not an ordinary non-root runner")
    return Path(os.environ["RUNNER_TEMP"]).resolve(strict=True)


def kvm_identity():
    node=os.lstat(DEVICE)
    group=grp.getgrnam("kvm").gr_gid
    require(stat.S_ISCHR(node.st_mode) and (os.major(node.st_rdev),os.minor(node.st_rdev))==(10,232)
            and node.st_uid==0 and node.st_gid==group and group!=0 and stat.S_IMODE(node.st_mode)==0o660,
            "BLOCKED unexpected KVM device/group/mode")
    return {"device":node.st_dev,"inode":node.st_ino,"rdev":node.st_rdev,
            "owner":node.st_uid,"group":node.st_gid,"mode":stat.S_IMODE(node.st_mode)}


def read_acl():
    require(Path("/usr/bin/getfacl").is_file() and Path("/usr/bin/setfacl").is_file() and
            Path("/usr/bin/sudo").is_file(),"BLOCKED existing ACL tools unavailable")
    return subprocess.check_output(["/usr/bin/getfacl","-cpn",DEVICE],text=True,
                                   env={"PATH":"/usr/bin:/bin","LC_ALL":"C"},timeout=10).strip()


def set_acl(*args):
    # Only the fixed executable, device node and fixed permitted arguments.
    result=subprocess.run(["/usr/bin/sudo","-n","--","/usr/bin/setfacl",*args,DEVICE],
                          capture_output=True,text=True,timeout=15,check=False,
                          env={"PATH":"/usr/bin:/bin","LC_ALL":"C"})
    require(result.returncode==0,"BLOCKED noninteractive narrow KVM ACL operation denied")


def expected_acl(uid):
    return f"user::rw-\nuser:{uid}:rw-\ngroup::rw-\nmask::rw-\nother::---"


def receipt_path():
    return runner_root()/"tinyasr-kvm-acl"/"original.json"


def restore_acl():
    path=receipt_path()
    if not path.exists():
        return
    require(not path.is_symlink() and stat.S_ISREG(path.lstat().st_mode) and
            path.stat().st_uid==os.getuid() and stat.S_IMODE(path.stat().st_mode)==0o600 and
            path.stat().st_size<4096,"BLOCKED invalid ACL restore receipt")
    saved=json.loads(path.read_text())
    uid=os.getuid()
    require(saved["uid"]==uid and saved["acl"]==BASE_ACL and saved["identity"]==kvm_identity(),
            "BLOCKED ACL restore identity differs")
    current=read_acl()
    if current!=BASE_ACL:
        require(current==expected_acl(uid),"BLOCKED unexpected ACL state; refuse remove other entries")
        # Original ACL is the exact minimal three-entry form. Removing
        # extensions restores that original ACL, not someone else's rules.
        set_acl("-b")
    require(kvm_identity()==saved["identity"] and read_acl()==saved["acl"],
            "BLOCKED exact KVM ACL restoration not established")
    print("PASS exact original KVM ACL restored and verified",flush=True)


def api_probe():
    fd=os.open(DEVICE,os.O_RDWR|os.O_CLOEXEC|os.O_NOFOLLOW)
    try:return fcntl.ioctl(fd,0xAE00,0)
    finally:os.close(fd)


@contextlib.contextmanager
def kvm_access():
    runner_root()
    identity=kvm_identity()
    print("KVM node identity: char 10:232 root:kvm 0660",flush=True)
    try:version=api_probe()
    except PermissionError:
        uid=os.getuid();acl=read_acl()
        require(acl==BASE_ACL,"BLOCKED unexpected original KVM ACL")
        path=receipt_path()
        path.parent.mkdir(mode=0o700)
        with path.open("x") as out:
            os.fchmod(out.fileno(),0o600)
            json.dump({"uid":uid,"acl":acl,"identity":identity},out)
            out.flush();os.fsync(out.fileno())
        try:
            set_acl("-m",f"u:{uid}:rw")
            require(kvm_identity()==identity and read_acl()==expected_acl(uid),
                    "BLOCKED narrow KVM ACL readback differs")
            require(api_probe()==12,"BLOCKED KVM API12 unavailable after narrow ACL")
            print("PASS exact runner-only temporary KVM ACL, ordinary UID API12",flush=True)
            yield
        finally:
            restore_acl()
    else:
        require(version==12,"BLOCKED unexpected KVM API")
        print("PASS existing ordinary KVM API12, no ACL mutation",flush=True)
        yield


def host():
    runner=runner_root()
    require(shutil.disk_usage(runner).free>=MIN_FREE,"BLOCKED insufficient scratch disk before approved large acquisition")
    print("Host",platform.machine(),platform.release(),"free scratch bytes",shutil.disk_usage(runner).free,flush=True)
    gradle=shutil.which("gradle")
    require(gradle is not None,"BLOCKED preinstalled Gradle unavailable")
    # Private home/cache even for the version query.
    home=runner/"tinyasr-gradle-preflight"
    home.mkdir(mode=0o700)
    env=dict(os.environ,HOME=str(home),GRADLE_USER_HOME=str(home/"gradle"))
    output=subprocess.check_output([gradle,"--version"],env=env,text=True,stderr=subprocess.STDOUT)
    versions=re.findall(r"(?m)^Gradle ([^\s]+)$",output)
    print("Installed Gradle",versions,flush=True)
    gradle = Path(gradle) if versions==["9.8.0"] else None
    sdk=Path(os.environ["ANDROID_HOME"]).resolve(strict=True)
    for path in (sdk/"platforms/android-36/android.jar",sdk/"build-tools/36.0.0/aapt2",
                 sdk/"build-tools/36.0.0/zipalign",sdk/"build-tools/36.0.0/apksigner",sdk/"platform-tools/adb"):
        require(path.is_file(),"BLOCKED required existing SDK36 tools unavailable")
    props=(sdk/"build-tools/36.0.0/source.properties").read_text()
    require(re.search(r"(?m)^Pkg.Revision\s*=\s*36\.0\.0\s*$",props),"BLOCKED SDK build-tools pin mismatch")
    require(re.search(r"(?m)^AndroidVersion.ApiLevel\s*=\s*36\s*$",(sdk/"platforms/android-36/source.properties").read_text()),
            "BLOCKED platform API36 pin mismatch")
    print("PASS existing SDK API36/build-tools36.0.0; private copy only",flush=True)
    return sdk,gradle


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


def official_url(url,hosts):
    from urllib.parse import urlsplit
    parsed=urlsplit(url)
    return parsed.scheme=="https" and parsed.hostname in hosts and parsed.username is None and parsed.password is None


def gradle_metadata():
    hosts={"services.gradle.org","downloads.gradle.org","github.com","release-assets.githubusercontent.com"}
    with urllib.request.urlopen(GRADLE_URL+".sha256",timeout=30) as response:
        require(official_url(response.geturl(),hosts),"unexpected Gradle checksum origin")
        require(response.read(128).decode("ascii").strip()==GRADLE_SHA,"official Gradle SHA256 differs")
    with urllib.request.urlopen(urllib.request.Request(GRADLE_URL,method="HEAD"),timeout=60) as response:
        require(official_url(response.geturl(),hosts),"unexpected Gradle origin")
        require(response.headers.get("Content-Length")==str(GRADLE_SIZE),"official Gradle size differs")
    print("PASS official Gradle9.8.0 metadata",GRADLE_SIZE,GRADLE_SHA,flush=True)
    return {"url":GRADLE_URL,"size":GRADLE_SIZE,"sha256":GRADLE_SHA,"hosts":hosts}


def rust_target_metadata():
    host={"static.rust-lang.org"}
    with urllib.request.urlopen(RUST_CHANNEL,timeout=30) as response:
        require(response.geturl()==RUST_CHANNEL,"Rust channel metadata redirect")
        raw=response.read(2*1024*1024+1)
    require(len(raw)<=2*1024*1024,"oversized Rust channel manifest")
    with urllib.request.urlopen(RUST_CHANNEL+".sha256",timeout=30) as response:
        require(official_url(response.geturl(),host),"Rust manifest checksum origin differs")
        digest=response.read(256).decode("ascii").split()[0]
    require(hashlib.sha256(raw).hexdigest()==digest,"official Rust manifest checksum differs")
    data=tomllib.loads(raw.decode())
    require(data["pkg"]["rust"]["version"].startswith("1.98.0 "),"Rust channel version differs")
    record=data["pkg"]["rust-std"]["target"][RUST_TARGET]
    url=record["xz_url"];sha=record["xz_hash"]
    require(record["available"] and official_url(url,host) and
            url.endswith("/rust-std-1.98.0-"+RUST_TARGET+".tar.xz") and
            re.fullmatch(r"[0-9a-f]{64}",sha),"Rust exact target identity differs")
    with urllib.request.urlopen(url+".sha256",timeout=30) as response:
        require(official_url(response.geturl(),host) and response.read(256).decode("ascii").split()[0]==sha,
                "Rust target checksum differs")
    with urllib.request.urlopen(urllib.request.Request(url,method="HEAD"),timeout=45) as response:
        require(official_url(response.geturl(),host),"Rust target origin differs")
        size=int(response.headers["Content-Length"])
    require(0<size<=50_000_000,"Rust target component exceeds approved ordinary bound")
    print("PASS fixed Rust target metadata",RUST_TARGET,size,sha,flush=True)
    return {"url":url,"size":size,"sha256":sha,"hosts":host}


if __name__=="__main__":
    if sys.argv[1:]==["--restore-acl"]:
        restore_acl()
    else:
        require(not sys.argv[1:],"unexpected arguments")
        def interrupted(_signum,_frame):
            raise KeyboardInterrupt("runner interrupted")
        signal.signal(signal.SIGTERM,interrupted)
        signal.signal(signal.SIGINT,interrupted)
        # Scope ACL only while this approved process needs KVM. Always
        # restore on exit; workflow has an independent always cleanup.
        runner_root()
        require(shutil.disk_usage(runner_root()).free>=MIN_FREE,"BLOCKED insufficient scratch disk")
        with kvm_access():
            _,gradle=host()
            if gradle is None:gradle_metadata()
            checked_packages()
            rust_target_metadata()
