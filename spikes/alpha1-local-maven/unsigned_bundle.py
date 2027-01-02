#!/usr/bin/env python3
"""Local unsigned shape, only the independently reviewed #147 private receipt."""
import argparse
import json
from pathlib import Path
import shutil
import sys
import zipfile

sys.dont_write_bytecode=True
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"maven-handoff"))
from assemble import ordinary,private,scan,hash_file,require,outside_checkout,read_json

RECEIPT_SHA="0c5a28aeaf11cfb5fc738fadb63194586c86880045268d6c7651b4be8f7365da"
ROOT_DOC="top/aporia/tinyasr/tinyasr-kmp/0.1.0-alpha.1/tinyasr-kmp-0.1.0-alpha.1-javadoc.jar"
DOC_README="""# TinyASR KMP — documentation pointer

This is a documentation placeholder for the common metadata artifact,
not generated Javadoc or a runtime artifact.

TinyASR KMP provides offline speech recognition with a task-oriented
Kotlin Multiplatform API. Start with the project documentation:
https://github.com/ic-timon/tinyasr-kmp

Use the SDK with a host-supplied, verified local model catalog and
16 kHz mono float PCM. Core does not request microphone permissions
or implicitly download models. For example, given an installed
catalog and PCM samples:

    withTinyAsr(installed) { asr ->
        val result = asr.transcribe(PcmSource.fromSamples(samples), Language.English)
    }

See the project README for public API imports, model composition and
platform-specific constraints. This private alpha shape is not a
published release.
"""

def identity(p):
    return {"size":p.stat().st_size,"sha256":hash_file(p)}

def documentation(path):
    with zipfile.ZipFile(path,"x",compression=zipfile.ZIP_STORED) as z:
        for name,data in (("META-INF/MANIFEST.MF",b"Manifest-Version: 1.0\r\n\r\n"),
                          ("README.md",DOC_README.encode())):
            item=zipfile.ZipInfo(name,(1980,1,1,0,0,0))
            item.create_system=3;item.external_attr=0o100644<<16
            z.writestr(item,data)
    with zipfile.ZipFile(path) as z:
        require(z.namelist()==["META-INF/MANIFEST.MF","README.md"] and
                z.read("README.md")==DOC_README.encode(),"wrong generated documentation pointer")

def assemble(repo,evidence,output):
    repo,evidence,output=map(private,(repo,evidence,output))
    outside_checkout(output)
    require(not output.exists() and output.parent.is_dir(),"new private output required")
    receipt=ordinary(evidence,"inventory.json")
    require(hash_file(receipt)==RECEIPT_SHA,"reviewed receipt digest differs")
    row=read_json(receipt)
    files=row["files"];notices=row["notices"]
    require(len(files)==16 and ROOT_DOC not in files,"unexpected reviewed artifact set")
    bookkeeping=set()
    for file in files:
        prefix=file.rsplit("/",1)[0]
        bookkeeping.update((prefix+"/_remote.repositories",prefix.rsplit("/",1)[0]+"/maven-metadata-local.xml"))
    require(scan(repo)-bookkeeping==set(files),"missing or extra input artifact")
    require(scan(evidence)==set(notices)|{"inventory.json","SHA256SUMS"},"missing or extra input evidence")
    for name,value in files.items():
        p=ordinary(repo,name)
        require(identity(p)==value,"reviewed artifact differs")
        if name.endswith(".module"):
            meta=read_json(p)
            for variant in meta["variants"]:
                for f in variant.get("files",[]):
                    require(f["url"]!=Path(ROOT_DOC).name,"existing GMM references generated classifier")
    for name,sha in notices.items():
        require(hash_file(ordinary(evidence,name))==sha,"reviewed notice differs")
    expected_sum="".join(f"{v['sha256']}  {name}\n" for name,v in sorted(files.items()))
    require(ordinary(evidence,"SHA256SUMS").read_text()==expected_sum,"reviewed inventory checksum differs")
    output.mkdir(mode=0o700)
    stage=output/".staging";stage.mkdir(mode=0o700)
    try:
        target=stage/"repo"
        for name,value in sorted(files.items()):
            p=target/name;p.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(repo/name,p)
            require(identity(p)==value,"artifact copy differs")
        documentation(target/ROOT_DOC)
        unsigned={**files,ROOT_DOC:identity(target/ROOT_DOC)}
        sidecars={}
        for name in sorted(unsigned):
            for algorithm in ("md5","sha1"):
                checksum=target/(name+"."+algorithm)
                with checksum.open("x",encoding="ascii") as stream:
                    stream.write(hash_file(target/name,algorithm))
                sidecars[name+"."+algorithm]=identity(checksum)
        require(scan(target)==set(unsigned)|set(sidecars),"unexpected unsigned output")
        for name,sha in sorted(notices.items()):
            p=stage/"notices"/name;p.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(evidence/name,p)
            require(hash_file(p)==sha,"notice copy differs")
        (stage/"unsigned.json").write_text(json.dumps({
            "scope":"private unsigned local Mac ARM64 core shape, NOT release",
            "inputReceiptSha256":RECEIPT_SHA,"files":unsigned,"checksums":sidecars,
            "documentation":{"root":"README pointer, not generated Javadoc",
                             "jvm":"unchanged Toolchain placeholder","macosArm64":"unchanged Toolchain placeholder (KLIB)"},
            "notices":notices,"signatures":"absent"
        },indent=2,sort_keys=True)+"\n")
        stage.rename(output/"complete")
    except BaseException:
        shutil.rmtree(stage);output.rmdir();raise
    print("PASS local unsigned shape: 17 artifacts, 34 checksum files, 4 notices; no signatures")

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("repo","evidence","output"):p.add_argument("--"+name,type=Path,required=True)
    a=p.parse_args();assemble(a.repo,a.evidence,a.output)
