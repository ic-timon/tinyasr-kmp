#!/usr/bin/env python3
"""Offline comparison of separately observed release/validation receipts. No network or mutations."""
import argparse
import json
from pathlib import Path
import re
import sys

sys.dont_write_bytecode=True
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"maven-handoff"))
from assemble import hash_file,ordinary,private,read_json,require,scan,outside_checkout

REPO="ic-timon/tinyasr-kmp"
MANIFEST_ASSET="release-manifest.json"

def shape(row,keys,label):
    require(isinstance(row,dict) and set(row)==set(keys.split()),"invalid "+label+" fields")

def digest(value,n=64):
    require(isinstance(value,str) and re.fullmatch(f"[0-9a-f]{{{n}}}",value),"invalid digest")
    return value

def exact_json(left,right):
    # Python equality aliases true/1 and 1/1.0; opaque receipt identities
    # must preserve their normalized JSON value types recursively.
    return json.dumps(left,sort_keys=True,separators=(",",":"),allow_nan=False)==json.dumps(
        right,sort_keys=True,separators=(",",":"),allow_nan=False)

def identity(path):
    return {"sha256":hash_file(path),"size":path.stat().st_size}

def validate_identity(plan):
    require(plan["repository"]==REPO and isinstance(plan["version"],str) and
            re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[a-zA-Z0-9]+(?:[.-][a-zA-Z0-9]+)*)?",plan["version"]) and
            plan["tag"]=="v"+plan["version"] and type(plan["prerelease"]) is bool and
            type(plan["synthetic"]) is bool,"wrong reviewed identity")
    digest(plan["commit"],40);digest(plan["manifestSha256"])

def validate_file_identity(row):
    shape(row,"sha256 size","artifact identity");digest(row["sha256"])
    require(type(row["size"]) is int and row["size"]>=0,"invalid artifact size")

def release_handoff(plan,manifest_path,root,release,prior=None):
    shape(plan,"repository version tag commit prerelease manifestSha256 synthetic","reviewed plan")
    validate_identity(plan)
    require(manifest_path.is_file() and manifest_path.resolve()==manifest_path.absolute() and
            hash_file(manifest_path)==plan["manifestSha256"],"reviewed manifest digest differs")
    manifest=read_json(manifest_path)
    shape(manifest,"repository version tag commit files githubFiles centralBundle","manifest")
    fields=("repository","version","tag","commit")
    require(all(manifest[k]==plan[k] for k in fields),"manifest coordinate/commit differs")
    root=private(root);outside_checkout(root);files=manifest["files"]
    require(isinstance(files,dict) and files and scan(root)==set(files),"missing or extra reviewed files")
    for name,expected in files.items():
        validate_file_identity(expected)
        require(identity(ordinary(root,name))==expected,"reviewed artifact differs")
    github=manifest["githubFiles"]
    require(isinstance(github,list) and github and len(github)==len(set(github)) and
            all(name in files for name in github),"invalid GitHub asset selection")
    central=manifest["centralBundle"]
    require(central in files,"missing reviewed Central bundle")
    assets={MANIFEST_ASSET:identity(manifest_path)}
    for name in github:
        key=Path(name).name
        require(key not in assets and re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._-]*",key),"GitHub asset name collision")
        assets[key]=files[name]
    shape(release,"repository tag resolvedCommit releaseId draft prerelease result assets synthetic","GitHub receipt")
    require(isinstance(release["assets"],dict),"invalid release asset identities")
    for expected in release["assets"].values():validate_file_identity(expected)
    require(type(release["releaseId"]) is int and release["releaseId"]>0 and
            release["repository"]==REPO and release["tag"]==plan["tag"] and
            release["resolvedCommit"]==plan["commit"] and release["draft"] is False and
            release["prerelease"] is plan["prerelease"] and release["synthetic"] is plan["synthetic"] and
            exact_json(release["assets"],assets),"GitHub release identity differs")
    result={**{k:plan[k] for k in fields},"manifestSha256":plan["manifestSha256"],
            "releaseId":release["releaseId"],"prerelease":plan["prerelease"],"synthetic":plan["synthetic"],
            "centralBundle":files[central],"authorization":"none"}
    if prior is None:
        require(release["result"]=="created","existing release requires prior reviewed handoff")
    else:
        require(release["result"]=="existing" and exact_json(prior,result),"retry release identity differs")
    return result

def central_handoff(handoff,upload,status,prior=None):
    shape(handoff,"repository version tag commit manifestSha256 releaseId prerelease synthetic centralBundle authorization","handoff")
    validate_identity(handoff);validate_file_identity(handoff["centralBundle"])
    require(type(handoff["releaseId"]) is int and handoff["releaseId"]>0 and
            handoff["authorization"]=="none","unexpected handoff identity/authorization")
    shape(upload,"handoff publishingType deploymentId result","Central upload receipt")
    require(exact_json(upload["handoff"],handoff) and upload["publishingType"]=="USER_MANAGED" and
            upload["result"] in ("uploaded","existing"),"Central upload identity differs")
    deployment=upload["deploymentId"]
    require(isinstance(deployment,str) and re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}",deployment),"invalid deployment ID")
    exact={"handoff":handoff,"deploymentId":deployment,"publishingType":"USER_MANAGED"}
    if prior is None:
        require(upload["result"]=="uploaded","existing deployment requires prior reviewed receipt")
    else:
        require(upload["result"]=="existing" and exact_json(prior,exact),"retry deployment identity differs")
    shape(status,"deploymentId deploymentState errors","Central status receipt")
    require(status["deploymentId"]==deployment and status["errors"]=={},"Central status identity or errors")
    state=status["deploymentState"]
    require(state in ("PENDING","VALIDATING","VALIDATED","PUBLISHING","PUBLISHED"),"Central deployment failed or unknown")
    return {"binding":exact,"state":state,
            "validationObserved":state in ("VALIDATED","PUBLISHED"),
            "publicationObserved":state=="PUBLISHED","authorization":"none"}

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="command",required=True)
    gh=sub.add_parser("github")
    for name in ("plan","manifest","files","release"):gh.add_argument("--"+name,type=Path,required=True)
    gh.add_argument("--prior",type=Path)
    ce=sub.add_parser("central")
    for name in ("handoff","upload","status"):ce.add_argument("--"+name,type=Path,required=True)
    ce.add_argument("--prior",type=Path)
    a=p.parse_args()
    prior=read_json(a.prior) if a.prior else None
    if a.command=="github":out=release_handoff(read_json(a.plan),a.manifest,a.files,read_json(a.release),prior)
    else:out=central_handoff(read_json(a.handoff),read_json(a.upload),read_json(a.status),prior)
    print(json.dumps(out,indent=2,sort_keys=True))
