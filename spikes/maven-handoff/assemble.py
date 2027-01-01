#!/usr/bin/env python3
"""Offline private Maven handoff from explicitly reviewed receipts; never release admission."""
import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import sys
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
sys.path.insert(0,str(ROOT/"model-packs/jvm"))
from packs import outside_checkout

GROUP="top.aporia.tinyasr"
BASE="tinyasr-kmp"
VERSION="0.1.0-alpha.1"
COORD=f"{GROUP}:{BASE}:{VERSION}"
PREFIX=GROUP.replace(".","/")
UPSTREAM="c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
NOTICE_NAMES={"LICENSE","NOTICE","docs/third-party/NOTICE.md","docs/third-party/licenses/tinyasr-source-Apache-2.0.txt"}

def require(condition,message):
    if not condition:raise ValueError(message)

def read_json(path):
    def unique(rows):
        result={}
        for key,value in rows:
            require(key not in result,"duplicate JSON key")
            result[key]=value
        return result
    return json.loads(path.read_text(),object_pairs_hook=unique)

def ordinary(root,name):
    require(isinstance(name,str) and name==str(PurePosixPath(name)) and
            not name.startswith("/") and all(x not in (".","..") for x in name.split("/")),
            "unsafe input path")
    p=root/name
    require(p.resolve()==p and p.is_file(),"ordinary input file required")
    return p

def hash_file(path,algo="sha256"):
    with path.open("rb") as stream:return hashlib.file_digest(stream,algo).hexdigest()

def private(path):
    p=path.absolute()
    require(p==p.resolve() and p.is_relative_to(Path("/tmp").resolve()),"physical private scratch required")
    return p

def scan(root):
    require(root.is_dir() and root==root.resolve(),"ordinary input directory required")
    result=set()
    for p in root.rglob("*"):
        require(not p.is_symlink() and (p.is_file() or p.is_dir()),"unexpected special input")
        if p.is_file():result.add(p.relative_to(root).as_posix())
    return result

def validate_plan(plan):
    require(plan.keys()=={"coordinate","sourceCommit","upstream","abi","producers"} and
            plan["coordinate"]==COORD and plan["upstream"]==UPSTREAM and plan["abi"]==10 and
            re.fullmatch("[0-9a-f]{40}",plan["sourceCommit"]),"wrong plan identity")
    expected=set()
    for name,producer in plan["producers"].items():
        require(re.fullmatch("[a-z0-9-]+",name) and producer.keys()=={"scope","receiptSha256","sourceCommit","modules"} and
                producer["sourceCommit"]==plan["sourceCommit"] and
                producer["scope"].startswith("local ") and producer["scope"].endswith(", not release") and
                re.fullmatch("[0-9a-f]{64}",producer["receiptSha256"]),"unreviewed producer declaration")
        modules=producer["modules"]
        require(isinstance(modules,list) and bool(modules) and len(modules)==len(set(modules)) and
                all(re.fullmatch(r"tinyasr-kmp(?:-[a-z0-9]+)?",m) for m in modules),"invalid module ownership")
        require(not expected.intersection(modules),"module collision")
        expected.update(modules)
    require(BASE in expected and len(expected)>1,"root/leaf ownership missing")
    return expected

def verify_graph(files,modules):
    metadata={};variants_by_module={}
    for module in modules:
        stem=f"{PREFIX}/{module}/{VERSION}/{module}-{VERSION}"
        require(stem+".module" in files and stem+".pom" in files,"missing module metadata")
        meta=read_json(files[stem+".module"])
        metadata[module]=meta
        variants={}
        for variant in meta["variants"]:
            name=variant.get("name");attrs=variant.get("attributes")
            require(isinstance(name,str) and bool(name) and name not in variants,"missing or duplicate variant name")
            require(isinstance(attrs,dict) and all(isinstance(attrs.get(k),str) and attrs[k]
                    for k in ("org.jetbrains.kotlin.platform.type","org.gradle.usage")),"missing variant attributes")
            variants[name]=variant
        variants_by_module[module]=variants
    for module in modules:
        stem=f"{PREFIX}/{module}/{VERSION}/{module}-{VERSION}"
        require(stem+".module" in files and stem+".pom" in files,"missing module metadata")
        meta=metadata[module]
        component=meta["component"]
        require(all(component.get(k)==v for k,v in {"group":GROUP,"module":BASE,"version":VERSION}.items()),"wrong component")
        want_url=None if module==BASE else f"../../{BASE}/{VERSION}/{BASE}-{VERSION}.module"
        require(component.get("url")==want_url,"wrong component parent")
        redirects={};referenced=set()
        for variant in meta["variants"]:
            target=variant.get("available-at")
            if "available-at" in variant:
                require(isinstance(target,dict) and not variant.get("files"),"redirect has payload or invalid target")
                leaf=target["module"]
                require(module==BASE and leaf in modules-{BASE} and target=={
                    "group":GROUP,"module":leaf,"version":VERSION,
                    "url":f"../../{leaf}/{VERSION}/{leaf}-{VERSION}.module"},"wrong leaf redirect")
                matching=variants_by_module[leaf].get(variant["name"])
                require(matching is not None and "available-at" not in matching and
                        matching["attributes"]==variant["attributes"] and bool(matching.get("files")),
                        "leaf variant identity differs")
                redirects.setdefault(leaf,set()).add(variant["name"])
            else:
                require(bool(variant.get("files")),"missing concrete variant payload")
            for record in variant.get("files",[]):
                path=stem.rsplit("/",1)[0]+"/"+record["url"]
                require(path in files and "/" not in record["url"] and
                        files[path].stat().st_size==record["size"] and
                        all(hash_file(files[path],algo)==record[algo] for algo in ("sha1","md5")),"wrong metadata byte reference")
                referenced.add(path)
        require(referenced and all(path.startswith(stem+".") or path.startswith(stem+"-") for path in referenced),
                "missing or wrong module payload reference")
        require(set(redirects)==(modules-{BASE} if module==BASE else set()),"missing leaf redirect")
        for leaf,names in redirects.items():
            require(names==set(variants_by_module[leaf]),"missing leaf variant redirect")
        ns={"m":"http://maven.apache.org/POM/4.0.0"}
        pom=ET.parse(files[stem+".pom"])
        require([pom.findtext("m:"+key,namespaces=ns) for key in ("groupId","artifactId","version")]==
                [GROUP,module,VERSION],"wrong POM identity")

def assemble(plan,producers,output):
    modules=validate_plan(plan)
    require(set(producers)==set(plan["producers"]),"missing or unexpected producer")
    output=private(output)
    outside_checkout(output)
    require(not output.exists() and output.parent.is_dir(),"new private output required")
    files={};identities={};notice_files={};notice_hashes=None
    for name,decl in plan["producers"].items():
        repo,notices,receipt=producers[name]
        repo,notices=private(repo),private(notices)
        require(receipt.resolve()==receipt and receipt.is_file() and
                hash_file(receipt)==decl["receiptSha256"],"reviewed receipt digest differs")
        row=read_json(receipt)
        require(row["coordinate"]==COORD and row["scope"]==decl["scope"] and
                row["abi"]==10 and row["upstream"]==UPSTREAM,"producer receipt identity differs")
        require("sourceCommit" not in row or row["sourceCommit"]==decl["sourceCommit"],
                "producer receipt source differs")
        expected=set(row["files"])
        actual=scan(repo)
        # These two Maven-local bookkeeping names are not distributable
        # metadata and are deliberately absent from the reviewed receipt.
        bookkeeping={f"{PREFIX}/{module}/maven-metadata-local.xml" for module in decl["modules"]}|{
            f"{PREFIX}/{module}/{VERSION}/_remote.repositories" for module in decl["modules"]}
        require(actual-bookkeeping==expected,"missing or extra producer files")
        observed=set()
        for path,identity in row["files"].items():
            parts=path.split("/")
            require(len(parts)==6 and "/".join(parts[:3])==PREFIX and
                    parts[3] in decl["modules"] and parts[4]==VERSION and
                    parts[5].startswith((parts[3]+"-"+VERSION+".",parts[3]+"-"+VERSION+"-")),"wrong coordinate path")
            p=ordinary(repo,path)
            require(identity=={"size":p.stat().st_size,"sha256":hash_file(p)},"artifact digest differs")
            require(path not in files,"file collision")
            observed.add(parts[3]);files[path]=p;identities[path]=identity
        require(observed==set(decl["modules"]),"missing producer module")
        require(set(row["notices"])==NOTICE_NAMES and scan(notices)-{"inventory.json"}==NOTICE_NAMES,"unexpected notice set")
        if (notices/"inventory.json").exists():
            require(ordinary(notices,"inventory.json").read_bytes()==receipt.read_bytes(),"local receipt copy differs")
        for path,sha in row["notices"].items():
            p=ordinary(notices,path)
            require(hash_file(p)==sha,"notice digest differs")
            notice_files[path]=p
        require(notice_hashes is None or notice_hashes==row["notices"],"producer notice mismatch")
        notice_hashes=row["notices"]
    verify_graph(files,modules)
    # Exclusive private container, then publish the complete staged tree
    # with a single rename inside that container. No overwrite of a previous
    # handoff, or marker that pretends an interrupted copy is complete.
    output.mkdir(mode=0o700)
    stage=output/".staging";stage.mkdir(mode=0o700)
    try:
        for path,src in sorted(files.items()):
            dest=stage/"repo"/path;dest.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(src,dest)
            require({"size":dest.stat().st_size,"sha256":hash_file(dest)}==identities[path],"copy identity differs")
        for path,src in sorted(notice_files.items()):
            dest=stage/"notices"/path;dest.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(src,dest);require(hash_file(dest)==notice_hashes[path],"copied notice differs")
        (stage/"handoff.json").write_text(json.dumps({"scope":"private development handoff, NOT release",
            "plan":plan,"files":identities,"notices":notice_hashes},sort_keys=True,indent=2)+"\n")
        stage.rename(output/"complete")
    except BaseException:
        shutil.rmtree(stage);output.rmdir()
        raise
    print("PASS private handoff:",len(files),"files,",len(modules),"modules; NOT release admission")

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--plan",type=Path,required=True)
    p.add_argument("--producer",nargs=4,action="append",required=True,metavar=("ID","REPO","NOTICES","REVIEWED_RECEIPT"))
    p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    require(len(a.producer)==len({row[0] for row in a.producer}),"duplicate producer")
    assemble(read_json(a.plan),{row[0]:tuple(Path(x).absolute() for x in row[1:]) for row in a.producer},a.output)
