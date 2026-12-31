#!/usr/bin/env python3
"""Fallback standalone simulator SDK process, only the explicit owned UUID."""
import argparse
import hashlib
import importlib.util
import json
import re
import subprocess
import sys
from pathlib import Path
sys.dont_write_bytecode=True
spec=importlib.util.spec_from_file_location("owned",Path(__file__).with_name("run-owned.py"))
owned=importlib.util.module_from_spec(spec);spec.loader.exec_module(owned)


def identity(path,want):
    owned.need(owned.regular(path) and path.stat().st_size==want["size"],"file size/type differs")
    with path.open("rb") as file:
        owned.need(hashlib.file_digest(file,"sha256").hexdigest()==want["sha256"],"file digest differs")


def run(work,app_build,cli,attempt=None):
    work=work.resolve(strict=True)
    owned.need(work.is_relative_to(Path("/tmp").resolve()) and work.name.startswith("tinyasr-ios-sim-proof."),"private owned scratch required")
    device_set=work/"devices"
    owned.need(device_set.is_dir() and device_set.resolve()==device_set,"explicit owned set required")
    for name in ("owned-uuid","initial-devices.json","created-devices.json"):
        owned.need(owned.regular(work/name),"missing creation receipt")
    uuid=(work/"owned-uuid").read_text().strip()
    owned.need(re.fullmatch(r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}",uuid),"invalid UUID")
    owned.need(not owned.devices(json.loads((work/"initial-devices.json").read_text())),"initial set not empty")
    creation=json.loads((work/"created-devices.json").read_text())
    records=owned.devices(creation)
    owned.need(len(records)==1 and len(creation["devices"].get(owned.RUNTIME,[]))==1 and
               records[0]["udid"]==uuid and records[0]["name"]==owned.NAME and
               records[0]["deviceTypeIdentifier"]==owned.DEVICE and records[0]["state"]=="Shutdown","wrong created device")
    cli=cli.resolve(strict=True);app_build=app_build.resolve(strict=True)
    owned.need(cli.is_relative_to(work) and app_build.is_relative_to(work),"only private artifact paths")
    cli_receipt=json.loads((cli/"cli-receipt.json").read_text())
    app_receipt=json.loads((app_build/"app-receipt.json").read_text())
    owned.need(cli_receipt["platform"]==7 and cli_receipt["dependencies"]==app_receipt["dependencies"],"wrong SDK CLI dependency receipt")
    exe=cli/"sdk-probe.kexe";identity(exe,cli_receipt["executable"])
    subprocess.run(["/usr/bin/codesign","--verify","--strict",str(exe)],check=True,timeout=30)
    # Explicit distinct repeat receipt/storage namespace; no cleanup or overwrite.
    if attempt is not None:owned.need(re.fullmatch(r"[A-Za-z0-9_-]{1,32}",attempt),"invalid repeat namespace")
    log_prefix="cli" if attempt is None else "cli-"+attempt
    if attempt is not None:
        owned.need(not any(work.glob(log_prefix+"-*.log")) and not (work/(log_prefix+"-runtime-receipt.txt")).exists(),
                   "repeat receipt namespace already used")
    prefix=["/usr/bin/xcrun","simctl","--set",str(device_set)]
    def sim(*args,timeout=60,check=True):
        proc=subprocess.run(prefix+list(args),capture_output=True,text=True,timeout=timeout,check=False)
        if check and proc.returncode:
            (work/(log_prefix+"-"+args[0]+"-failure.log")).write_text((proc.stdout+proc.stderr)[:16384])
            proc.check_returncode()
        return proc
    def state():
        snapshot=json.loads(sim("list","devices","--json").stdout)
        records=owned.devices(snapshot)
        owned.need(len(records)==1 and len(snapshot["devices"].get(owned.RUNTIME,[]))==1 and
                   records[0]["udid"]==uuid and records[0]["name"]==owned.NAME and
                   records[0]["deviceTypeIdentifier"]==owned.DEVICE,"owned device changed")
        return records[0]["state"]
    owned.need(state()=="Shutdown","owned simulator must start shutdown")
    try:
        sim("boot",uuid,timeout=90)
        sim("bootstatus",uuid,"-b",timeout=300)
        owned.need(state()=="Booted","owned simulator not booted")
        app=Path(sim("get_app_container",uuid,owned.BUNDLE,"app").stdout.strip()).resolve(strict=True)
        data=Path(sim("get_app_container",uuid,owned.BUNDLE,"data").stdout.strip()).resolve(strict=True)
        for path in (app,data):owned.need(path.is_relative_to(device_set/uuid/"data"),"installed artifact escaped owned device")
        owned.need(app.name=="TinyAsrSDKProbe.app","unexpected installed bundle")
        identity(app/"en.f32le",app_receipt["pcm"])
        for name,want in app_receipt["models"].items():
            pack="latin" if name=="en-es-it-pt.tzf.gz" else "common"
            identity(app/"TinyASRModels"/(pack+".bundle")/name,want)
        root=data
        if attempt is not None:
            root=data/("tinyasr-sdk-cli-attempt-"+attempt)
            root.mkdir(mode=0o700)
            owned.need(root.resolve()==root,"repeat storage escaped scoped data")
        owned.need(not (root/"tinyasr-sdk-cli-models").exists(),"CLI store must be new")
        result=sim("spawn",uuid,str(exe),str(app),str(root),timeout=120,check=False)
        (work/(log_prefix+"-spawn.log")).write_text((result.stdout+result.stderr)[:16384])
        result.check_returncode()
        value=result.stdout.strip()
        owned.need(re.fullmatch(r"PASS abi=10 fileUnits=[1-9][0-9]* liveUnits=[1-9][0-9]* autoExact=true cancelNoTerminal=true reuseSilence=true closed=true",value),"standalone SDK receipt missing")
        (work/(log_prefix+"-runtime-receipt.txt")).write_text(value+"\n")
        print(value)
    finally:
        shut=sim("shutdown",uuid,timeout=120,check=False)
        (work/(log_prefix+"-shutdown.log")).write_text(shut.stdout+shut.stderr)
        owned.need(state()=="Shutdown","owned simulator shutdown unconfirmed")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for option in ("work","app-build","cli"):p.add_argument("--"+option,type=Path,required=True)
    p.add_argument("--attempt",help="optional unused private repeat namespace (no data reset)")
    a=p.parse_args();run(a.work,a.app_build,a.cli,a.attempt)
