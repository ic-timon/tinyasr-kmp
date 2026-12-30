#!/usr/bin/env python3
"""Prepare declared provenance offline; never contacts device or proves observation."""
import argparse
from pathlib import Path
from strict_compare import INPUTS, canonical, read_file, read_trace, read_rows, sha, strict_json, validate_trace

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--trace",required=True,type=Path)
p.add_argument("--artifact",required=True,type=Path)
p.add_argument("--role",required=True,choices=("jni","direct","mac"))
p.add_argument("--run-id",required=True)
p.add_argument("--device-id",required=True,help="opaque operator-assigned actual run/device identity, not a serial query")
p.add_argument("--arch",required=True)
p.add_argument("--page-size",required=True,type=int,choices=(4096,16384,65536))
p.add_argument("--kind",required=True,choices=("observed","synthetic"))
p.add_argument("--verified-inputs",type=Path,help="operator-reviewed actual device input SHA table, required for observed")
p.add_argument("--output",required=True,type=Path)
a=p.parse_args()
try:
    trace=read_trace(a.trace)
    validate_trace(read_rows(trace))
    if a.kind=="observed":
        if not a.verified_inputs:p.error("observed requires actual verified input SHA table")
        inputs=strict_json(read_file(a.verified_inputs).decode())
        if inputs!=INPUTS:p.error("actual input table does not match pinned inputs")
        if a.arch not in (("arm64",) if a.role=="mac" else ("arm64-v8a","x86_64")):p.error("role architecture mismatch")
    else:
        # Targets only; synthetic runs do not attest actual model/PCM contents.
        inputs=INPUTS
    for value in (a.run_id,a.device_id,a.arch):
        if not 0<len(value)<=128:p.error("invalid declared identity")
    artifact=read_file(a.artifact)
    manifest=dict(schema=2,role=a.role,runId=a.run_id,deviceId=a.device_id,arch=a.arch,
                  pageSize=a.page_size,abi=10,kind=a.kind,inputs=inputs,
                  artifactSha256=sha(artifact),traceSha256=sha(trace))
    with a.output.open("xb") as f:f.write(canonical(manifest)+b"\n")
except (ValueError,TypeError,KeyError,OverflowError,OSError,RecursionError) as e:
    p.error("invalid evidence: "+str(e))
print("Declared provenance sealed; independent actual observation remains required")
