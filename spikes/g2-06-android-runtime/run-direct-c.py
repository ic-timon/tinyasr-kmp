#!/usr/bin/env python3
"""Supplemental same-device direct C control, only owned scratch emulator."""
import argparse
import hashlib
import os
import shlex
import subprocess
from pathlib import Path
from validation_inputs import PINNED, verified_bytes

FIXTURES={"en":("en-es-it-pt.tzf","en"),"zh":("zh.tzf","zh-Hans"),"yue":("yue.tzf","yue"),
          "silence":("en-es-it-pt.tzf","en"),"en-repeat":("en-es-it-pt.tzf","en")}
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--adb",required=True,type=Path)
p.add_argument("--server-port",required=True,type=int)
p.add_argument("--emulator-port",required=True,type=int)
p.add_argument("--adb-pid",required=True,type=int)
p.add_argument("--emulator-pid",required=True,type=int)
p.add_argument("--avd-name",required=True)
p.add_argument("--binary",required=True,type=Path)
p.add_argument("--binary-sha",required=True)
p.add_argument("--smoke",required=True,type=Path)
p.add_argument("--output",required=True,type=Path)
p.add_argument("--cases",nargs="+",choices=FIXTURES,required=True)
p.add_argument("--full-trace",action="store_true",help="explicit reference-v2 binary with fixture argument; no legacy trace substitution")
args=p.parse_args()
assert args.server_port!=5037 and args.emulator_port>=5554 and args.emulator_port%2==0
assert args.avd_name.startswith("tinyasr_g2_06_")
assert os.environ.get("ADB_USB")==os.environ.get("ADB_MDNS")==os.environ.get("ADB_EMU")=="0"
assert os.environ.get("ADB_SERVER_SOCKET")==f"tcp:127.0.0.1:{args.server_port}"
for pid,port in ((args.adb_pid,args.server_port),(args.emulator_pid,args.emulator_port+1)):
    result=subprocess.run(["lsof","-a","-p",str(pid),f"-iTCP:{port}","-sTCP:LISTEN"],capture_output=True,text=True)
    assert result.returncode==0 and "LISTEN" in result.stdout and ("localhost:" in result.stdout or "127.0.0.1:" in result.stdout)
command=subprocess.check_output(["ps","-p",str(args.emulator_pid),"-o","command="],text=True)
assert args.avd_name in command and str(args.emulator_port) in command
base=[str(args.adb),"-H","127.0.0.1","-P",str(args.server_port),"-s",f"127.0.0.1:{args.emulator_port+1}"]
def call(*arguments,timeout=120):
    os.kill(args.adb_pid,0); os.kill(args.emulator_pid,0)
    return subprocess.run([*base,*arguments],capture_output=True,timeout=timeout,check=True)
assert call("shell","getprop ro.kernel.qemu").stdout.strip()==b"1"
assert call("shell","getprop sys.boot_completed").stdout.strip()==b"1"
args.output.mkdir()
names={FIXTURES[x][0] for x in args.cases}|{"silero_vad.onnx","tinylid.bin","tinypar.tpar"}
paths={"reference":args.binary}
hashes={"reference":args.binary_sha}
verified_bytes(args.binary,args.binary_sha)
for name in sorted(names):
    path="models-粵語🙂/"+name
    verified_bytes(args.smoke/path,PINNED[path])
    paths[name]=args.smoke/path; hashes[name]=PINNED[path]
for name in args.cases:
    path=f"pcm/{name}.f32le"
    if name=="en-repeat":
        en=verified_bytes(args.smoke/"pcm/en.f32le",PINNED["pcm/en.f32le"])
        silence=verified_bytes(args.smoke/"pcm/silence.f32le",PINNED["pcm/silence.f32le"])
        repeat=args.output/"en-repeat.f32le"; repeat.write_bytes(silence.join([en]*4))
        digest="6db2815eb04ffd680b87ea335cb6b49e275f84ef118b05e8b8e18691411586ed"
        verified_bytes(repeat,digest); paths[name+".f32le"]=repeat; hashes[name+".f32le"]=digest
    else:
        verified_bytes(args.smoke/path,PINNED[path])
        paths[name+".f32le"]=args.smoke/path; hashes[name+".f32le"]=PINNED[path]
remote=f"/data/local/tmp/tinyasr-g2-06-direct-{args.emulator_pid}"
# Exclusive test directory, on this ephemeral emulator only.
call("shell","mkdir "+shlex.quote(remote))
for name,path in paths.items():
    print(call("push",str(path),remote+"/"+name).stdout.decode(),end="")
cmd="cd "+shlex.quote(remote)+"; chmod 700 reference; sha256sum "+" ".join(shlex.quote(name) for name in paths)
actual=call("shell",cmd).stdout.decode()
(args.output/"device-hashes.log").write_text(actual)
assert {name:sha for sha,name in (line.split() for line in actual.splitlines())}==hashes
for name in args.cases:
    model,lang=FIXTURES[name]
    arguments=(model,"silero_vad.onnx","tinylid.bin","tinypar.tpar",name+".f32le",lang)
    if args.full_trace:arguments+=(name,)
    cmd="cd "+shlex.quote(remote)+"; ./reference "+ " ".join(shlex.quote(x) for x in arguments)
    result=call("shell",cmd,timeout=480)
    (args.output/(f"direct-v2-{name}.jsonl" if args.full_trace else f"direct-c-{name}.jsonl")).write_bytes(result.stdout)
    (args.output/f"direct-c-{name}.stderr").write_bytes(result.stderr)
    print(f"Captured {name}: {len(result.stdout)} bytes",flush=True)
