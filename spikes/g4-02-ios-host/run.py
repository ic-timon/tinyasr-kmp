#!/usr/bin/env python3
"""One ordinary app launch on the already approved explicit simulator UUID."""
import argparse
import hashlib
import importlib.util
import json
import re
import subprocess
import sys
import time
from pathlib import Path
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location("owned",ROOT/"spikes/g4-01-ios-simulator/run-owned.py")
owned=importlib.util.module_from_spec(spec);spec.loader.exec_module(owned)
BUNDLE="io.github.ictimon.tinyasr.normal-host-probe"


def identity(path,want):
    owned.need(owned.regular(path) and path.stat().st_size==want["size"],"artifact type/size differs")
    with path.open("rb") as file:
        owned.need(hashlib.file_digest(file,"sha256").hexdigest()==want["sha256"],"artifact digest differs")


def run(work,build):
    work=work.resolve(strict=True);build=build.resolve(strict=True)
    owned.need(work.is_relative_to(Path("/tmp").resolve()) and work.name.startswith("tinyasr-ios-sim-proof."),"owned simulator work required")
    owned.need(build.is_relative_to(Path("/tmp").resolve()) and build.parent.name.startswith("tinyasr-ios-normal-host."),"private normal host build required")
    device_set=work/"devices"
    owned.need(device_set.is_dir() and device_set.resolve()==device_set,"explicit owned device set required")
    for name in ("owned-uuid","initial-devices.json","created-devices.json"):
        owned.need(owned.regular(work/name),"missing owned creation receipt")
    uuid=(work/"owned-uuid").read_text().strip()
    owned.need(re.fullmatch(r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}",uuid),"invalid UUID")
    owned.need(not owned.devices(json.loads((work/"initial-devices.json").read_text())),"initial set not empty")
    creation=json.loads((work/"created-devices.json").read_text())
    records=owned.devices(creation)
    owned.need(len(records)==1 and len(creation["devices"].get(owned.RUNTIME,[]))==1 and
               records[0]["udid"]==uuid and records[0]["name"]==owned.NAME and
               records[0]["deviceTypeIdentifier"]==owned.DEVICE and records[0]["state"]=="Shutdown","wrong created device")
    receipt=json.loads((build/"host-receipt.json").read_text())
    app=build/"TinyAsrNormalHost.app"
    bundle_id=receipt["bundle"]
    owned.need(bundle_id in (BUNDLE,BUNDLE+"-diagnostic") and receipt["platform"]==7 and receipt["minimum"]==0x000f0000,"wrong signed host receipt")
    identity(app/"TinyAsrNormalHost",receipt["executable"])
    identity(app/"Frameworks/TinyAsrHostProbe.framework/TinyAsrHostProbe",receipt["framework"])
    subprocess.run(["/usr/bin/codesign","--verify","--strict","--deep",str(app)],check=True,timeout=30)
    output=build.parent/("runtime-diagnostic" if bundle_id.endswith("-diagnostic") else "runtime");output.mkdir(mode=0o700)
    cmd=["/usr/bin/xcrun","simctl","--set",str(device_set)]
    def sim(*args,timeout=60,check=True):
        p=subprocess.run(cmd+list(args),capture_output=True,text=True,timeout=timeout,check=False)
        if check and p.returncode:
            (output/(args[0]+"-failure.log")).write_text((p.stdout+p.stderr)[:16384])
            p.check_returncode()
        return p
    def state():
        snapshot=json.loads(sim("list","devices","--json").stdout)
        records=owned.devices(snapshot)
        owned.need(len(records)==1 and len(snapshot["devices"].get(owned.RUNTIME,[]))==1 and
                   records[0]["udid"]==uuid and records[0]["name"]==owned.NAME and
                   records[0]["deviceTypeIdentifier"]==owned.DEVICE,"owned device changed")
        return records[0]["state"]
    owned.need(state()=="Shutdown","owned simulator must be Shutdown")
    installed=False
    try:
        sim("boot",uuid,timeout=90)
        status=sim("bootstatus",uuid,"-b",timeout=300)
        (output/"bootstatus.log").write_text(status.stdout+status.stderr)
        owned.need(state()=="Booted","owned simulator not booted")
        before=sim("get_app_container",uuid,bundle_id,"app",check=False)
        owned.need(before.returncode!=0 and ("No such file" in before.stderr or "code=2" in before.stderr),
                   "new test bundle missing status not established; no install")
        sim("install",uuid,str(app),timeout=120)
        installed=True
        container=Path(sim("get_app_container",uuid,bundle_id,"data").stdout.strip()).resolve(strict=True)
        owned.need(container.is_relative_to(device_set/uuid/"data"),"app data escaped owned set")
        result=container/"Documents/tinyasr-normal-host-receipt.txt"
        owned.need(not result.exists() and not result.is_symlink(),"existing normal host receipt")
        launch=sim("launch",uuid,bundle_id,check=False,timeout=60)
        launch_log=launch.stdout+launch.stderr
        (output/"launch.log").write_text(launch_log[:16384])
        # Only the previously observed no-process-handle anomaly permits
        # waiting for a receipt; never retry a launch.
        if launch.returncode and not (launch.returncode==3 and "did not return a process handle nor launch error" in launch_log):
            launch.check_returncode()
        deadline=time.monotonic()+120
        last=""
        while time.monotonic()<deadline:
            if result.exists():
                owned.need(owned.regular(result) and result.resolve().is_relative_to(container) and result.stat().st_size<=512,"invalid aggregate receipt")
                value=result.read_text().strip()
                if value!=last:
                    with (output/"stages.log").open("a") as f:f.write(value+"\n")
                    last=value
                if value.startswith("FAIL"):raise ValueError("actual host SDK "+value)
                if value.startswith("PASS"):
                    owned.need(re.fullmatch(r"PASS abi=10 fileUnits=[1-9][0-9]* liveUnits=[1-9][0-9]* autoExact=true reuseSilence=true closed=true",value),"invalid SDK result")
                    (output/"runtime-receipt.txt").write_text(value+"\n")
                    print(value);return
            time.sleep(.25)
        raise TimeoutError("normal host receipt timed out; last stage="+(last or "none"))
    finally:
        try:
            if installed:
                stop=sim("terminate",uuid,bundle_id,check=False)
                (output/"terminate.log").write_text(stop.stdout+stop.stderr)
        finally:
            shutdown=sim("shutdown",uuid,check=False,timeout=120)
            (output/"shutdown.log").write_text(shutdown.stdout+shutdown.stderr)
            owned.need(state()=="Shutdown","owned simulator shutdown unconfirmed")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--work",type=Path,required=True);p.add_argument("--build",type=Path,required=True)
    a=p.parse_args();run(a.work,a.build)
