#!/usr/bin/env python3
"""Mac arm64 C ABI smoke using only verified supplied local source and model cache."""
import argparse, gzip, hashlib, json, os, shutil, subprocess, sys
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
FIX=ROOT/"tests/fixtures"
def check(b,identity):
    if len(b)!=identity["size"] or hashlib.sha256(b).hexdigest()!=identity["sha256"]:
        raise ValueError("locked identity mismatch")
    return b
def main():
    a=argparse.ArgumentParser()
    for key in ("source","models","output"): a.add_argument("--"+key,type=Path,required=True)
    a=a.parse_args(); w=a.output.resolve(); w.mkdir()
    lock=json.loads((ROOT/"upstream.lock").read_text()); m=json.loads((FIX/"manifest.json").read_text())
    def git(expr): return subprocess.check_output(["git","-C",str(a.source),"rev-parse",expr],text=True).strip()
    assert git("HEAD")==lock["source"]["commit"] and git("HEAD^{tree}")==lock["source"]["tree"]
    src=w/"source";src.mkdir()
    for name, identity in lock["source"]["source_files"].items():
        p=src/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(check((a.source/name).read_bytes(),identity))
    p=src/"Cargo.lock";p.write_bytes(check((a.source/"Cargo.lock").read_bytes(),lock["source"]["cargo_resolution"]["root"]["generated_lock"]))
    models=w/"models";models.mkdir()
    for name in ("zh.tzf.gz","en-es-it-pt.tzf.gz","yue.tzf.gz","silero_vad.onnx.gz","tinylid.bin.gz","tinypar.tpar.gz"):
        e=lock["models"]["runtime"]["models/"+name]
        raw=gzip.decompress(check((a.models/name).read_bytes(),e["hf_lfs"]))
        (models/name.removesuffix(".gz")).write_bytes(check(raw,e["verified_bytes"]["decoded"]))
    env={**os.environ,"CARGO_HOME":str(w/"cargo"),"CARGO_TARGET_DIR":str(w/"target")}
    subprocess.run(["cargo","+1.98.0","build","--offline","--locked","--release","--features","c-api"],cwd=src,env=env,check=True)
    exe=w/"reference"
    subprocess.run(["clang","-std=c11","-O2","-Wall","-Wextra","-I",str(src/"include"),str(Path(__file__).with_name("reference.c")),str(w/"target/release/libtinyasr.a"),"-framework","Security","-framework","CoreFoundation","-o",str(exe)],check=True)
    subprocess.run([sys.executable,str(FIX/"prepare.py"),"--output",str(w/"pcm")],check=True)
    cases=[(x["id"],x["model"]["pack"].removesuffix(".gz"),x["model"]["language"]) for x in m["speech"]]+[("silence","en-es-it-pt.tzf","en")]
    en=(w/"pcm/en.f32le").read_bytes(); silence=(w/"pcm/silence.f32le").read_bytes()
    (w/"pcm/en-repeat.f32le").write_bytes((en+silence)*3+en)
    cases.append(("en-repeat","en-es-it-pt.tzf","en"))
    for id,pack,lang in cases:
        with (w/(id+".jsonl")).open("w") as out:
            subprocess.run([str(exe),str(models/pack),str(models/"silero_vad.onnx"),str(models/"tinylid.bin"),str(models/"tinypar.tpar"),str(w/"pcm"/(id+".f32le")),lang],stdout=out,check=True)
        print("PASS",id,flush=True)
if __name__=="__main__":main()
