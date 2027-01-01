#!/usr/bin/env python3
"""Actual bounded Linux selective model-pack producer and source-free consumer."""
import hashlib
import importlib.util
import json
import os
import platform
import shutil
import sys
import urllib.request
import zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"spikes/linux-x64-jvm"))
import run as shared
b,ci=shared.b,shared.ci
spec=importlib.util.spec_from_file_location("jvm_packs",ROOT/"model-packs/jvm/packs.py")
packs=importlib.util.module_from_spec(spec);spec.loader.exec_module(packs)
spec=importlib.util.spec_from_file_location("fixture",ROOT/"tests/fixtures/prepare.py")
fixture=importlib.util.module_from_spec(spec);spec.loader.exec_module(fixture)
SELECT=["latin"]
CORE_ROOT="org.tinyasr.g2check:tinyasr-kmp:0.0.1-g2-07"

def fetch_models(work):
    root=work/"selected-hf";root.mkdir()
    files=[f for name in packs.selection(SELECT) for f in packs.OPTIONAL_PINS[name][2]]
    b.require(set(files)=={"en-es-it-pt.tzf.gz","silero_vad.onnx.gz","tinylid.bin.gz"} and len(files)==3,"unexpected model closure")
    b.require(sum(packs.pinned(f)[0]["size"] for f in files)==38016698,"unexpected total model bytes")
    for name in files:
        want,decoded,_=packs.pinned(name)
        url=packs.MODELS["repository"]+"/resolve/"+packs.PIN+"/models/"+name
        h=hashlib.sha256();size=0
        with urllib.request.urlopen(url,timeout=60) as response,(root/name).open("xb") as out:
            b.require(response.geturl().startswith("https://"),"insecure model redirect")
            while chunk:=response.read(65536):
                size+=len(chunk);b.require(size<=want["size"],"model size bound")
                h.update(chunk);out.write(chunk)
        b.require(size==want["size"] and h.hexdigest()==want["sha256"],"encoded model pin")
        packs.verify(root/name,want,decoded)
        print("Verified exact selected HF model",name,size,want["sha256"],decoded["sha256"],flush=True)
    b.require({p.name for p in root.iterdir()}==set(files),"unexpected model inputs")
    return root

def prepare_pcm(work):
    root=ROOT/"tests/fixtures"
    manifest=json.loads((root/"manifest.json").read_text())
    item=next(x for x in manifest["speech"] if x["id"]=="en")
    for name,record in manifest["license_files"].items():
        fixture.verified_identity((root/record["filename"]).read_bytes(),record,name)
    raw=(root/item["source_wav"]["filename"]).read_bytes()
    fixture.verified_identity(raw,item["source_wav"],"English source")
    pcm,observed=fixture.wav_float32_mono16k(raw)
    fixture.verified_identity(pcm,item["pcm"],"English PCM")
    b.require(observed["frames"]==item["pcm"]["frames"],"PCM frame mismatch")
    path=work/"english.f32le";path.write_bytes(pcm)
    print("Verified English PCM",observed["frames"],item["pcm"]["sha256"],flush=True)
    return path

def main():
    b.require(platform.system()=="Linux" and platform.machine()=="x86_64","wrong runner")
    work=Path(sys.argv[1]).resolve();work.mkdir(mode=0o700)
    env=ci.env_for(work,"linux-x64-selective-packs")
    ci.preflight("common-jvm",env)
    models=fetch_models(work)
    producer=work/"bindings";shared.run(sys.executable,ROOT/"model-packs/jvm/packs.py","prepare","--pack","latin","--output",producer)
    b.require({x.name for x in producer.iterdir() if x.is_dir()}=={"common","latin"},"unexpected binding modules")
    checkout=work/"source";ci.fetch_source(checkout)
    lib,digest,key=shared.build_native(work,checkout,"x64")
    shared.stage(work,lib,digest,key,env,"x64",coordinate=CORE_ROOT)
    build=work/"bindings-build"
    shared.run(*shared.cli(producer,env,"build","-p","jvm","--build-dir="+str(build)),cwd=producer,env=env)
    repo=work/"pack-repo";shared.run(sys.executable,ROOT/"model-packs/jvm/packs.py","stage","--pack","latin","--build",build,"--models",models,"--output",repo)
    receipt=json.loads((repo/"pack-receipt.json").read_text())
    b.require(set(receipt)=={"common","latin"},"unexpected stage receipt")
    model_group=repo/packs.GROUP.replace(".","/")
    b.require({p.name for p in model_group.iterdir()}=={"tinyasr-model-common","tinyasr-model-latin"},"unexpected pack coordinates")
    for name in ("common","latin"):
        jar=model_group/f"tinyasr-model-{name}"/packs.VERSION/f"tinyasr-model-{name}-{packs.VERSION}.jar"
        with zipfile.ZipFile(jar) as z:
            b.require({n for n in z.namelist() if n.startswith("tinyasr-models/")}==
                      {f"tinyasr-models/{name}/{file}" for file in packs.OPTIONAL_PINS[name][2]},"unexpected packaged models")
    shutil.copytree(model_group,work/"maven"/packs.GROUP.replace(".","/"))
    # The consumer sees only ordinary private Maven coordinates and PCM.
    pcm=prepare_pcm(work)
    consumer=work/"consumer";app=consumer/"app";(app/"src").mkdir(parents=True)
    shared.copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    template=(ROOT/"model-packs/jvm/consumer.module.yaml").read_text().replace("  - org.tinyasr.localpacks:tinyasr-model-mandarin:0.0.2-local\n","")
    (app/"module.yaml").write_text(template)
    shutil.copyfile(Path(__file__).with_name("Main.kt"),app/"src/Main.kt")
    store=work/"store";store.mkdir(mode=0o700)
    env["TINYASR_PACK_STORE"]=str(store);env["TINYASR_PACK_PCM"]=str(pcm)
    output=shared.run(*shared.cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),cwd=consumer,env=env,capture=True)
    print(output)
    b.require("PASS Linux selective bundled Latin/common Auto exact LIVE;" in output,"missing actual consumer receipt")
    expected={packs.pinned(f)[1]["sha256"]:packs.pinned(f)[1] for name in packs.selection(SELECT) for f in packs.OPTIONAL_PINS[name][2]}
    blobs=store/".tinyasr-blobs-v1"
    b.require({p.name for p in blobs.iterdir()}==expected.keys(),"unexpected installed decoded blobs")
    for sha,pin in expected.items():packs.verify(blobs/sha/"content",pin)
    b.require({p.name for p in (store/".tinyasr-packs-v1").iterdir()}=={packs.optional_revision(name) for name in packs.selection(SELECT)},"unexpected pack installation markers")
    print("PASS exact three decoded SHA blobs; no unselected model or coordinate",flush=True)

if __name__=="__main__":main()
