#!/usr/bin/env python3
"""Dry-only target plan for a future separately authorized SDK probe.

No subprocess, adb, emulator, device inventory, directory creation, install
or instrumentation. The live process/transport ownership gate is separate.
"""
import argparse
import hashlib
import json
import os
import re
import stat
from pathlib import Path

PACKAGE="spike.sdkprobe"
COMPONENT=PACKAGE+"/.SdkProbe"

def require(test,reason):
    if not test:raise ValueError(reason)

def plan(root,apk,sha,avd,serial,server_port,emulator_port):
    physical=root.resolve(strict=True)
    require(physical.is_relative_to(Path("/tmp").resolve()) and physical!=Path("/tmp").resolve(),
            "dedicated private scratch root required")
    require(not root.is_symlink() and root.absolute()==physical,"canonical root required")
    info=physical.stat()
    require(stat.S_ISDIR(info.st_mode) and info.st_uid==os.getuid() and stat.S_IMODE(info.st_mode)==0o700,
            "owned 0700 root required")
    require(re.fullmatch(r"tinyasr_sdk_probe_[a-z0-9]{8,32}",avd) is not None,"unique dedicated AVD name required")
    require(1024<=server_port<=65535 and server_port!=5037 and 5554<=emulator_port<=5682 and emulator_port%2==0
            and server_port not in (emulator_port,emulator_port+1),"isolated nondefault distinct ports required")
    require(serial==f"127.0.0.1:{emulator_port+1}","exact explicit loopback serial required")
    require(re.fullmatch(r"[0-9a-f]{64}",sha) is not None,"exact APK SHA required")
    require(apk.absolute()==apk.resolve(strict=True) and not apk.is_symlink() and
            apk.suffix==".apk" and apk.resolve().is_relative_to(Path("/tmp").resolve()) and
            stat.S_ISREG(apk.lstat().st_mode),"ordinary private scratch APK required")
    with apk.open("rb") as stream:
        require(hashlib.file_digest(stream,"sha256").hexdigest()==sha,"APK SHA differs")
    paths={key:physical/name for key,name in (
        ("HOME","home"),("ANDROID_USER_HOME","android-user"),("ANDROID_AVD_HOME","avd"),("TMPDIR","tmp"))}
    for path in paths.values():
        require(not path.is_symlink(),"symlink isolation path refused")
        if path.exists():
            info=path.stat()
            require(stat.S_ISDIR(info.st_mode) and info.st_uid==os.getuid() and
                    stat.S_IMODE(info.st_mode)==0o700,"isolated path must be owned 0700 directory")
    return {"status":"DRY_ONLY_LIVE_OWNERSHIP_AND_OWNER_OPT_IN_REQUIRED","avd":avd,"serial":serial,
            "apkSha256":sha,"isolatedEnvironment":{**{k:str(p) for k,p in paths.items()},
            "ADB_SERVER_SOCKET":f"tcp:127.0.0.1:{server_port}","ADB_USB":"0","ADB_MDNS":"0","ADB_EMU":"0"},
            "explicitSelector":["-H","127.0.0.1","-P",str(server_port),"-s",serial],
            "package":PACKAGE,"instrumentation":COMPONENT}

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("root","apk"):p.add_argument("--"+name,type=Path,required=True)
    for name in ("sha","avd","serial"):p.add_argument("--"+name,required=True)
    for name in ("server-port","emulator-port"):p.add_argument("--"+name,type=int,required=True)
    a=p.parse_args()
    print(json.dumps(plan(a.root,a.apk,a.sha,a.avd,a.serial,a.server_port,a.emulator_port),indent=2))
