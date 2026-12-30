#!/usr/bin/env python3
"""Run only a newly created, explicitly owned loopback emulator. Never autodiscover.

Start isolated adb/emulator per README first; this runner does not create,
enumerate, kill, or modify any other emulator or device.
"""
import argparse
import hashlib
import os
import re
import shlex
import subprocess
import time
from pathlib import Path
from validation_inputs import PINNED, inputs, verified_bytes

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--adb",required=True,type=Path)
p.add_argument("--server-port",type=int,required=True)
p.add_argument("--emulator-port",type=int,required=True)
p.add_argument("--adb-pid",type=int,required=True)
p.add_argument("--emulator-pid",type=int,required=True)
p.add_argument("--avd-name",required=True)
p.add_argument("--apk",required=True,type=Path)
p.add_argument("--smoke",required=True,type=Path)
p.add_argument("--reference",required=True,type=Path)
p.add_argument("--output",required=True,type=Path)
args=p.parse_args()
assert args.server_port!=5037 and args.emulator_port%2==0 and args.emulator_port>=5554
assert args.avd_name.startswith("tinyasr_g2_06_")
assert os.environ.get("ADB_USB")==os.environ.get("ADB_MDNS")==os.environ.get("ADB_EMU")=="0"
assert os.environ.get("ADB_SERVER_SOCKET")==f"tcp:127.0.0.1:{args.server_port}"
# macOS supplemental runner: validate both observed listening PIDs.
def owner(pid,port):
    result=subprocess.run(["lsof","-a","-p",str(pid),f"-iTCP:{port}","-sTCP:LISTEN"],capture_output=True,text=True)
    assert result.returncode==0 and "LISTEN" in result.stdout and ("localhost:" in result.stdout or "127.0.0.1:" in result.stdout),result.stdout
owner(args.adb_pid,args.server_port)
owner(args.emulator_pid,args.emulator_port+1)
command=subprocess.check_output(["ps","-p",str(args.emulator_pid),"-o","command="],text=True)
assert args.avd_name in command and str(args.emulator_port) in command, "not owned scratch emulator"
serial=f"127.0.0.1:{args.emulator_port+1}"
base=[str(args.adb),"-H","127.0.0.1","-P",str(args.server_port),"-s",serial]
package="spike.runtime"
activity=package+"/.RuntimeActivity"
args.output.mkdir()
def call(*arguments,input=None,check=True,timeout=90):
    # Never use an unqualified device command or default adb socket.
    os.kill(args.adb_pid,0); os.kill(args.emulator_pid,0)
    result=subprocess.run([*base,*arguments],input=input,capture_output=True,timeout=timeout)
    if check and result.returncode: raise RuntimeError(result.stderr.decode(errors="replace"))
    return result.stdout.decode(errors="replace")
def shell(command,**kw): return call("shell","-T",command,**kw)
def capture_trace_bytes(name):
    # Preserve exact app-private UTF-8 bytes, not errors="replace" or newline
    # rewriting; a failed retrieval remains visibly incomplete evidence.
    os.kill(args.adb_pid,0); os.kill(args.emulator_pid,0)
    result=subprocess.run([*base,"shell","-T","run-as "+package+" cat files/"+name],
                          capture_output=True,timeout=90)
    (args.output/name).write_bytes(result.stdout)
    if result.returncode:
        (args.output/(name+".retrieval-error")).write_bytes(result.stderr)
def prop(name): return shell("getprop "+name).strip()
assert call("get-state").strip()=="device"
assert prop("sys.boot_completed")=="1" and prop("ro.kernel.qemu")=="1"
platform=f"abi={prop('ro.product.cpu.abi')} sdk={prop('ro.build.version.sdk')} pageSize={shell('getconf PAGE_SIZE').strip()}"
(args.output/"device.txt").write_text(platform+"\n")
print(platform,flush=True)
assert prop("ro.product.cpu.abi") in ("arm64-v8a","x86_64")
files=inputs(args.smoke,args.reference)
assert call("install","-r",str(args.apk),timeout=120).strip().endswith("Success")
# Transfer only verified public fixtures/models into this disposable app's
# private storage. Do not push to shared external storage or embed in APK.
shell("run-as "+package+" mkdir -p "+ " ".join(shlex.quote("files/smoke/"+d) for d in ("models-粵語🙂","pcm","reference")))
for name,source in files.items():
    data=verified_bytes(source,PINNED[name])
    target=shlex.quote("files/smoke/"+name)
    shell("run-as "+package+" sh -c "+shlex.quote("cat > "+target),input=data,timeout=180)
    print("Transferred",name,len(data),hashlib.sha256(data).hexdigest(),flush=True)
def report():
    content=shell("run-as "+package+" cat files/runtime-report.txt",check=False)
    (args.output/"runtime-report.txt").write_text(content)
    if re.search(r"^FAIL ",content,re.MULTILINE): raise RuntimeError(content)
    return content
def wait(marker,timeout=480):
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        content=report()
        if marker in content:
            print(marker,flush=True); return
        time.sleep(1)
    raise TimeoutError(f"did not see {marker}; see scratch report")
try:
    print(shell("am start -W -n "+activity),flush=True)
    for n in range(1,4):
        wait(f"LIFECYCLE_READY_STOP {n}")
        # Real Activity onStop/onStart, only our freshly launched emulator.
        shell("input keyevent KEYCODE_HOME")
        wait(f"BACKGROUND_CLOSED {n}",timeout=45)
        print(shell("am start -W -n "+activity),flush=True)
        wait(f"FOREGROUND_REOPENED {n}",timeout=120)
    wait("PASS Android actual packaged runtime/reference/lifecycle",timeout=60)
finally:
    # Only own package PID and explicit device/log tag; no system log dump.
    report_text=shell("run-as "+package+" cat files/runtime-report.txt",check=False)
    (args.output/"runtime-report.txt").write_text(report_text)
    capture_trace_bytes("raw-events.jsonl")
    capture_trace_bytes("raw-schedule-v2.jsonl")
    pid=shell("pidof "+package,check=False).strip()
    if pid.isdecimal():
        (args.output/"logcat.txt").write_text(call("logcat","-d","--pid="+pid,"-s","TinyASRRuntime:I",check=False))
