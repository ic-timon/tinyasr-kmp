import copy
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from handoff import *

class TestHandoff(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory(dir="/tmp");self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name).resolve();self.files=self.root/"files";self.files.mkdir()
        (self.files/"sdk.zip").write_bytes(b"synthetic GitHub artifact")
        (self.files/"central.zip").write_bytes(b"synthetic Central artifact")
        self.manifest=self.root/"manifest.json"
        common={"repository":REPO,"version":"0.0.0-test","tag":"v0.0.0-test","commit":"a"*40}
        self.manifest.write_text(json.dumps({**common,"files":{p.name:identity(p) for p in self.files.iterdir()},
                "githubFiles":["sdk.zip"],"centralBundle":"central.zip"}))
        self.plan={**common,"manifestSha256":hash_file(self.manifest),"synthetic":True,"prerelease":True}
        self.release={"repository":REPO,"tag":common["tag"],"resolvedCommit":common["commit"],
                      "releaseId":123,"draft":False,"prerelease":True,"synthetic":True,"result":"created",
                      "assets":{"sdk.zip":identity(self.files/"sdk.zip"),MANIFEST_ASSET:identity(self.manifest)}}
    def test_release_cli_and_exact_retry(self):
        for name,row in (("plan",self.plan),("release",self.release)):
            (self.root/(name+".json")).write_text(json.dumps(row))
        result=subprocess.check_output([sys.executable,str(Path(__file__).with_name("handoff.py")),"github",
            "--plan",str(self.root/"plan.json"),"--manifest",str(self.manifest),"--files",str(self.files),
            "--release",str(self.root/"release.json")],text=True)
        prior=json.loads(result)
        self.assertEqual(prior["releaseId"],123);self.assertTrue(prior["synthetic"])
        existing={**self.release,"result":"existing"}
        self.assertEqual(release_handoff(self.plan,self.manifest,self.files,existing,prior),prior)
        with self.assertRaisesRegex(ValueError,"requires prior"):release_handoff(self.plan,self.manifest,self.files,existing)
        with self.assertRaisesRegex(ValueError,"retry release identity"):release_handoff(self.plan,self.manifest,self.files,{**existing,"releaseId":124},prior)
    def test_checkout_and_type_aliases(self):
        (self.root/".git").mkdir()
        with self.assertRaisesRegex(ValueError,"outside Git checkouts"):release_handoff(self.plan,self.manifest,self.files,self.release)
        (self.root/".git").rmdir()
        handoff=release_handoff(self.plan,self.manifest,self.files,self.release)
        existing={**self.release,"result":"existing"}
        with self.assertRaisesRegex(ValueError,"retry release identity"):release_handoff(
            self.plan,self.manifest,self.files,existing,{**handoff,"synthetic":1})
        upload={"handoff":{**handoff,"synthetic":1},"publishingType":"USER_MANAGED",
                "deploymentId":"12345678-1234-1234-1234-123456789abc","result":"uploaded"}
        status={"deploymentId":upload["deploymentId"],"deploymentState":"VALIDATED","errors":{}}
        with self.assertRaisesRegex(ValueError,"upload identity"):central_handoff(handoff,upload,status)
        upload["handoff"]=handoff
        prior=central_handoff(handoff,upload,status)["binding"]
        wrong=copy.deepcopy(prior);wrong["handoff"]["synthetic"]=1
        with self.assertRaisesRegex(ValueError,"retry deployment identity"):central_handoff(handoff,{**upload,"result":"existing"},status,wrong)

    def test_release_mismatch(self):
        for key,value in (("tag","v0.0.1"),("resolvedCommit","b"*40),("draft",True),("assets",{})):
            with self.subTest(key=key),self.assertRaisesRegex(ValueError,"GitHub release identity differs"):
                release_handoff(self.plan,self.manifest,self.files,{**self.release,key:value})
        (self.files/"sdk.zip").write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError,"reviewed artifact differs"):release_handoff(self.plan,self.manifest,self.files,self.release)
    def test_central_status_and_retry(self):
        handoff=release_handoff(self.plan,self.manifest,self.files,self.release)
        upload={"handoff":handoff,"publishingType":"USER_MANAGED","deploymentId":"12345678-1234-1234-1234-123456789abc","result":"uploaded"}
        status={"deploymentId":upload["deploymentId"],"deploymentState":"VALIDATED","errors":{}}
        result=central_handoff(handoff,upload,status)
        self.assertTrue(result["validationObserved"]);self.assertFalse(result["publicationObserved"])
        existing={**upload,"result":"existing"}
        published=central_handoff(handoff,existing,{**status,"deploymentState":"PUBLISHED"},result["binding"])
        self.assertTrue(published["publicationObserved"])
        pending=central_handoff(handoff,existing,{**status,"deploymentState":"VALIDATING"},result["binding"])
        self.assertFalse(pending["validationObserved"])
        with self.assertRaisesRegex(ValueError,"requires prior"):central_handoff(handoff,existing,status)
        for modified in ({**status,"deploymentState":"FAILED"},{**status,"errors":{"x":["error"]}},{**status,"deploymentId":"other"}):
            with self.assertRaises(ValueError):central_handoff(handoff,upload,modified)
        with self.assertRaisesRegex(ValueError,"upload identity"):central_handoff(handoff,{**upload,"publishingType":"AUTOMATIC"},status)

if __name__=="__main__":unittest.main()
