#!/usr/bin/env python3
"""Compile actual trace writer against verified header and inert stub, no inference."""
import argparse, json, subprocess, tempfile
from pathlib import Path
import strict_compare as sc
from validation_inputs import verified_bytes
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--header",type=Path,required=True)
a=p.parse_args()
lock=json.loads((sc.ROOT.parents[1]/"upstream.lock").read_text())
verified_bytes(a.header,lock["source"]["source_files"]["include/tinyasr.h"]["sha256"])
with tempfile.TemporaryDirectory(prefix="tinyasr-v2-stub-") as temp:
    d=Path(temp)
    executable=d/"synthetic-reference"
    subprocess.run(["clang","-std=c11","-D_POSIX_C_SOURCE=200809L","-Wall","-Wextra","-Werror",
                    "-fsanitize=address,undefined","-I",str(a.header.parent),
                    str(sc.ROOT/"reference-v2.c"),str(sc.ROOT/"reference-v2-test-stub.c"),
                    "-o",str(executable)],check=True)
    pcm=d/"zeros.f32le";pcm.write_bytes(b"\0"*(1601*4))
    data=subprocess.check_output([str(executable),"stub-model","stub-vad","stub-lid","stub-para",
                                  str(pcm),"en","synthetic"],timeout=10)
    records=sc.validate_trace(sc.read_rows(data),frames={"synthetic":1601})
    f=records["synthetic","FILE"];l=records["synthetic","LIVE"]
    assert [r["frameCount"] for r in f if r["kind"]=="push"]==[1600,1]
    assert [r["kind"] for r in f]==["push","next","push","next","next","finish","next"]
    assert f[3]["raw"]=='[{\r\n"text":"測試 \\"x\\"\\n","start":0,"end":0.1}]'
    assert sc.units("FILE",f)==sc.units("LIVE",l)==[('測試 "x"\n',0,.1,False)]
    assert f[-1]["raw"] is None and len(l)==3
print("PASS actual v2 C trace writer + inert synthetic stub; tail, null, phase, raw escaping")
