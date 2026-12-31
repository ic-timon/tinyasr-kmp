#!/usr/bin/env python3
"""Run only a fresh project-owned explicit Simulator UUID; no default devices."""
import argparse
import hashlib
import json
import re
import stat
import subprocess
import time
from pathlib import Path

BUNDLE="io.github.ictimon.tinyasr.sdk-sim-probe"
RUNTIME="com.apple.CoreSimulator.SimRuntime.iOS-27-0"
DEVICE="com.apple.CoreSimulator.SimDeviceType.iPhone-17"
NAME="TinyASR SDK Isolated"


def need(condition,message):
    if not condition: raise ValueError(message)


def regular(path):
    return stat.S_ISREG(path.lstat().st_mode) and not path.is_symlink()


def devices(value):
    return [item for entries in value["devices"].values() for item in entries]


def run(work,app):
    work=work.resolve(strict=True)
    need(work.is_relative_to(Path("/tmp").resolve()) and work.name.startswith("tinyasr-ios-sim-proof."),"private owned scratch required")
    device_set=work/"devices"
    need(device_set.is_dir() and device_set.resolve()==device_set,"explicit device set required")
    for filename in ("owned-uuid","initial-devices.json","created-devices.json"):
        need(regular(work/filename),"missing creation receipt")
    uuid=(work/"owned-uuid").read_text().strip()
    need(re.fullmatch(r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}",uuid),"invalid explicit UUID")
    need(not devices(json.loads((work/"initial-devices.json").read_text())),"initial set not empty")
    creation=json.loads((work/"created-devices.json").read_text())
    need(len(creation["devices"].get(RUNTIME,[]))==1,"wrong created runtime")
    created=devices(creation)
    need(len(created)==1 and created[0]["udid"]==uuid and created[0]["name"]==NAME
         and created[0]["deviceTypeIdentifier"]==DEVICE and created[0]["state"]=="Shutdown","creation receipt differs")
    app=app.resolve(strict=True)
    need(app.is_relative_to(work) and app.name=="TinyAsrSDKProbe.app","private scoped app required")
    receipt=app.parent/"app-receipt.json"
    need(regular(receipt),"app link receipt missing")
    pinned=json.loads(receipt.read_text())
    exe=app/"TinyAsrSDKProbe.kexe"
    need(regular(exe) and pinned["bundle"]==BUNDLE and pinned["platform"]==7,"wrong app receipt")
    with exe.open("rb") as f: need(hashlib.file_digest(f,"sha256").hexdigest()==pinned["executable"]["sha256"],"app executable differs")
    subprocess.run(["/usr/bin/codesign","--verify","--strict",str(app)],check=True,timeout=30)
    command=["/usr/bin/xcrun","simctl","--set",str(device_set)]
    def sim(*args,timeout=60,check=True):
        result=subprocess.run(command+list(args),capture_output=True,text=True,check=False,timeout=timeout)
        if check and result.returncode:
            (work/(args[0]+"-failure.log")).write_text((result.stdout+result.stderr)[:16384])
            result.check_returncode()
        return result
    def state():
        snapshot=json.loads(sim("list","devices","--json").stdout)
        need(len(snapshot["devices"].get(RUNTIME,[]))==1,"owned runtime changed")
        live=devices(snapshot)
        need(len(live)==1 and live[0]["udid"]==uuid and live[0]["name"]==NAME
             and live[0]["deviceTypeIdentifier"]==DEVICE,"owned set identity changed")
        return live[0]["state"]
    need(state()=="Shutdown","owned simulator must start shutdown")
    started=False
    install_attempt=False
    try:
        started=True
        sim("boot",uuid,timeout=90)
        status=sim("bootstatus",uuid,"-b",timeout=300)
        (work/"bootstatus.log").write_text(status.stdout+status.stderr)
        need(state()=="Booted","owned simulator not booted")
        install_attempt=True
        sim("install",uuid,str(app),timeout=120)
        container=Path(sim("get_app_container",uuid,BUNDLE,"data").stdout.strip()).resolve(strict=True)
        need(container.is_relative_to(device_set/uuid/"data") and container.is_dir(),"app data container escaped owned device")
        result=container/"Documents/tinyasr-sdk-receipt.txt"
        need(not result.exists() and not result.is_symlink(),"existing app receipt; stop")
        launched=sim("launch",uuid,BUNDLE,timeout=60,check=False)
        launch_log=launched.stdout+launched.stderr
        (work/"launch.log").write_text(launch_log[:16384])
        ambiguous=launched.returncode==3 and "did not return a process handle nor launch error" in launch_log
        if launched.returncode!=0 and not ambiguous:
            launched.check_returncode()
        # Precisely this observed no-handle error is ambiguous: a previous
        # exact terminate succeeded afterwards. Do not start another process;
        # only poll the already-owned app's private receipt under the same bound.
        deadline=time.monotonic()+120
        while time.monotonic()<deadline:
            if result.exists():
                need(regular(result) and result.resolve().is_relative_to(container) and result.stat().st_size<=512,"invalid app receipt")
                value=result.read_text().strip()
                if value.startswith("FAIL"):
                    raise ValueError("actual SDK app reported "+value)
                if value.startswith("PASS"):
                    need(re.fullmatch(r"PASS abi=10 fileUnits=[1-9][0-9]* liveUnits=[1-9][0-9]* autoExact=true cancelNoTerminal=true reuseSilence=true closed=true",value),"wrong SDK result")
                    (work/"runtime-receipt.txt").write_text(value+"\n")
                    print(value)
                    return
            time.sleep(.25)
        raise TimeoutError("actual app receipt timed out")
    finally:
        # No uninstall/erase/delete. Terminate only the known package and
        # shut down only the fresh exact UUID.
        if started:
            try:
                if install_attempt:
                    stopped=sim("terminate",uuid,BUNDLE,check=False)
                    (work/"terminate.log").write_text(stopped.stdout+stopped.stderr)
            finally:
                shut=sim("shutdown",uuid,timeout=120,check=False)
                (work/"shutdown.log").write_text(shut.stdout+shut.stderr)
                need(state()=="Shutdown","owned simulator shutdown unconfirmed")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--work",type=Path,required=True);p.add_argument("--app",type=Path,required=True)
    a=p.parse_args();run(a.work,a.app)
