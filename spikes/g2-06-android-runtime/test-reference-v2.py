#!/usr/bin/env python3
"""Compile real trace writer with inert stub; exact or synthetic test header, no inference."""
import argparse, json, os, shutil, subprocess, tempfile
from pathlib import Path
import strict_compare as sc
from validation_inputs import verified_bytes
p=argparse.ArgumentParser(description=__doc__)
headers=p.add_mutually_exclusive_group(required=True)
headers.add_argument("--header",type=Path,help="exact pinned upstream header (verified SHA256)")
headers.add_argument("--synthetic-header",action="store_true",help="inert test-only declarations, no real ABI proof")
a=p.parse_args()
if a.synthetic_header:
    header=sc.ROOT/"synthetic-header/tinyasr.h"
    print("SYNTHETIC TEST DECLARATIONS ONLY; no actual ABI or native runtime proof",flush=True)
else:
    header=a.header
    lock=json.loads((sc.ROOT.parents[1]/"upstream.lock").read_text())
    try:verified_bytes(header,lock["source"]["source_files"]["include/tinyasr.h"]["sha256"])
    except ValueError as failure:p.error(str(failure))
    print("Exact upstream header SHA256 verified; executable still inert",flush=True)
compiler=shutil.which("clang")
if not compiler:p.error("preinstalled clang required; no dependency installation or download")
subprocess.run([compiler,"--version"],check=True,timeout=10)
env=dict(os.environ,ASAN_OPTIONS="halt_on_error=1",UBSAN_OPTIONS="halt_on_error=1")
with tempfile.TemporaryDirectory(prefix="tinyasr-v2-stub-") as temp:
    d=Path(temp)
    executable=d/"synthetic-reference"
    subprocess.run([compiler,"-std=c11","-D_POSIX_C_SOURCE=200809L","-Wall","-Wextra","-Werror",
                    "-fsanitize=address,undefined","-I",str(header.parent),
                    str(sc.ROOT/"reference-v2.c"),str(sc.ROOT/"reference-v2-test-stub.c"),
                    "-o",str(executable)],check=True,timeout=60)
    pcm=d/"zeros.f32le";pcm.write_bytes(b"\0"*(1601*4))
    data=subprocess.check_output([str(executable),"stub-model","stub-vad","stub-lid","stub-para",
                                  str(pcm),"en","synthetic"],timeout=10,env=env)
    records=sc.validate_trace(sc.read_rows(data),frames={"synthetic":1601})
    f=records["synthetic","FILE"];l=records["synthetic","LIVE"]
    assert [r["frameCount"] for r in f if r["kind"]=="push"]==[1600,1]
    assert [r["kind"] for r in f]==["push","next","push","next","next","finish","next"]
    assert f[3]["raw"]=='[{\r\n"text":"測試 \\"x\\"\\n","start":0,"end":0.1}]'
    assert sc.units("FILE",f)==sc.units("LIVE",l)==[('測試 "x"\n',0,.1,False)]
    assert f[-1]["raw"] is None and len(l)==3
print("PASS actual v2 C trace writer + inert synthetic stub; tail, null, phase, raw escaping")
