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
            variants=[{"available-at":{"group":GROUP,"module":leaf,"version":VERSION,
                         "url":f"../../{leaf}/{VERSION}/{leaf}-{VERSION}.module"}} for leaf in leaves] if module==BASE else []
            body="synthetic non-artifact"
            variants.append({"files":[{"url":stem.split("/")[-1]+".jar","size":len(body),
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
    def test_modified_receipt_and_artifact(self):
        out=self.root/"out";repo,_,receipt=self.producers["one"]
        original=receipt.read_text();receipt.write_text(original+" ")
        with self.assertRaisesRegex(ValueError,"reviewed receipt digest differs"):assemble(self.plan,self.producers,out)
        receipt.write_text(original)
        next(repo.rglob("*.pom")).write_text("wrong")
        with self.assertRaisesRegex(ValueError,"artifact digest differs"):assemble(self.plan,self.producers,out)
        self.assertFalse(out.exists())

if __name__=="__main__":unittest.main()
