import contextlib
import copy
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from assemble import *

class HandoffTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(dir="/tmp");self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name).resolve()
        self.plan={"coordinate":COORD,"sourceCommit":"1"*40,"upstream":UPSTREAM,"abi":10,"producers":{}}
        self.producers={}
        self.producer("one",[BASE,BASE+"-jvm"],[BASE+"-jvm",BASE+"-macosarm64"])
        self.producer("two",[BASE+"-macosarm64"],[])
    def producer(self,name,modules,leaves):
        root=self.root/name;repo=root/"repo";notices=root/"notices"
        entries={}
        for module in modules:
            stem=f"{PREFIX}/{module}/{VERSION}/{module}-{VERSION}"
            component={"group":GROUP,"module":BASE,"version":VERSION}
            if module!=BASE:component["url"]=f"../../{BASE}/{VERSION}/{BASE}-{VERSION}.module"
            def identity(owner):
                platform="common" if owner==BASE else "jvm" if owner.endswith("-jvm") else "native"
                attrs={"org.jetbrains.kotlin.platform.type":platform,"org.gradle.usage":
                       {"common":"kotlin-metadata","jvm":"java-api","native":"kotlin-api"}[platform]}
                if platform=="native":attrs["org.jetbrains.kotlin.native.target"]="macos_arm64"
                return {"name":owner+"-api","attributes":attrs}
            variants=[{**identity(leaf),"available-at":{"group":GROUP,"module":leaf,"version":VERSION,
                         "url":f"../../{leaf}/{VERSION}/{leaf}-{VERSION}.module"}} for leaf in leaves] if module==BASE else []
            body="synthetic non-artifact"
            variants.append({**identity(module),"files":[{"url":stem.split("/")[-1]+".jar","size":len(body),
                "sha1":hashlib.sha1(body.encode()).hexdigest(),"md5":hashlib.md5(body.encode()).hexdigest()}]})
            for path,data in ((stem+".jar",body),(stem+".module",json.dumps({"component":component,"variants":variants})),
                (stem+".pom",f'<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>{GROUP}</groupId><artifactId>{module}</artifactId><version>{VERSION}</version></project>')):
                p=repo/path;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(data)
                entries[path]={"size":p.stat().st_size,"sha256":hash_file(p)}
        nh={}
        for path in NOTICE_NAMES:
            p=notices/path;p.parent.mkdir(parents=True,exist_ok=True);p.write_text("synthetic");nh[path]=hash_file(p)
        receipt=root/"receipt.json";scope=f"local synthetic {name}, not release"
        receipt.write_text(json.dumps({"coordinate":COORD,"scope":scope,"abi":10,"upstream":UPSTREAM,"files":entries,"notices":nh}))
        self.plan["producers"][name]={"scope":scope,"sourceCommit":self.plan["sourceCommit"],"receiptSha256":hash_file(receipt),"modules":modules}
        self.producers[name]=(repo,notices,receipt)
    def test_disjoint_and_exclusive(self):
        out=self.root/"out"
        with contextlib.redirect_stdout(io.StringIO()):assemble(self.plan,self.producers,out)
        self.assertTrue((out/"complete/handoff.json").exists())
        with self.assertRaisesRegex(ValueError,"new private output"):assemble(self.plan,self.producers,out)
    def test_missing_collision_and_mixed_version(self):
        out=self.root/"out"
        with self.assertRaisesRegex(ValueError,"missing or unexpected producer"):assemble(self.plan,{"one":self.producers["one"]},out)
        p=copy.deepcopy(self.plan);p["producers"]["two"]["modules"].append(BASE)
        with self.assertRaisesRegex(ValueError,"module collision"):assemble(p,self.producers,out)
        p=copy.deepcopy(self.plan);p["coordinate"]=COORD+"-other"
        with self.assertRaisesRegex(ValueError,"wrong plan identity"):assemble(p,self.producers,out)
        self.assertFalse(out.exists())
    def test_variant_identity_and_redirect_payload(self):
        combined={path:p for repo,_,_ in self.producers.values() for p in repo.rglob("*")
                  if p.is_file() for path in [p.relative_to(repo).as_posix()]}
        modules={BASE,BASE+"-jvm",BASE+"-macosarm64"}
        verify_graph(combined,modules)
        leaf=next(self.producers["two"][0].rglob("*.module"))
        old=leaf.read_text()
        meta=json.loads(old)
        meta["variants"][0]["attributes"]["org.jetbrains.kotlin.platform.type"]="jvm"
        leaf.write_text(json.dumps(meta))
        with self.assertRaisesRegex(ValueError,"leaf variant identity differs"):verify_graph(combined,modules)
        meta=json.loads(old);meta["variants"][0].pop("attributes")
        leaf.write_text(json.dumps(meta))
        with self.assertRaisesRegex(ValueError,"missing variant attributes"):verify_graph(combined,modules)
        leaf.write_text(old)
        root=next(p for p in self.producers["one"][0].rglob("*.module") if p.name==f"{BASE}-{VERSION}.module")
        meta=json.loads(root.read_text());old=root.read_text()
        meta["variants"][0]["files"]=meta["variants"][-1]["files"]
        root.write_text(json.dumps(meta))
        with self.assertRaisesRegex(ValueError,"redirect has payload"):verify_graph(combined,modules)
        meta=json.loads(old);meta["variants"].append(meta["variants"][0])
        root.write_text(json.dumps(meta))
        with self.assertRaisesRegex(ValueError,"duplicate variant name"):verify_graph(combined,modules)

    def test_explicit_receipt_source_mismatch(self):
        out=self.root/"out";_,_,receipt=self.producers["two"]
        row=json.loads(receipt.read_text());row["sourceCommit"]="2"*40
        receipt.write_text(json.dumps(row))
        self.plan["producers"]["two"]["receiptSha256"]=hash_file(receipt)
        with self.assertRaisesRegex(ValueError,"producer receipt source differs"):assemble(self.plan,self.producers,out)
        self.assertFalse(out.exists())

    def test_modified_receipt_and_artifact(self):
        out=self.root/"out";repo,_,receipt=self.producers["one"]
        original=receipt.read_text();receipt.write_text(original+" ")
        with self.assertRaisesRegex(ValueError,"reviewed receipt digest differs"):assemble(self.plan,self.producers,out)
        receipt.write_text(original)
        next(repo.rglob("*.pom")).write_text("wrong")
        with self.assertRaisesRegex(ValueError,"artifact digest differs"):assemble(self.plan,self.producers,out)
        self.assertFalse(out.exists())

if __name__=="__main__":unittest.main()
