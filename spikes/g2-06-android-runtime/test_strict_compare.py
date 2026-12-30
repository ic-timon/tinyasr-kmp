"""No device, no real model/audio execution. Historical evidence and synthetic mutations."""
import copy
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import strict_compare as sc

def synthetic(frames=sc.FRAMES):
    result=[]
    for fixture,total in frames.items():
        for mode in sc.MODES:
            index=0
            def add(kind,phase,start,count,raw):
                nonlocal index
                result.append(dict(schema=2,fixture=fixture,mode=mode,call=index,kind=kind,
                                   phase=phase,frameStart=start,frameCount=count,frameEnd=start+count,raw=raw))
                index+=1
            offset=0
            while offset<total:
                n=min(1600,total-offset)
                add("push","input",offset,n,None if mode=="FILE" else "[]")
                offset+=n
                if mode=="FILE":
                    if offset==total:
                        add("next","input",offset,0,'[{"text":"test","start":0,"end":0.1}]')
                    add("next","input",offset,0,None)
            add("finish","finish",total,0,None if mode=="FILE" else '[{"type":"commit","words":[{"text":"test","start":0,"end":0.1}]}]')
            if mode=="FILE":add("next","finish",total,0,None)
    return result

class StrictEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.frames={"synthetic":1601}
        self.rows=synthetic(self.frames)
    def valid(self,rows=None):
        return sc.validate_trace(self.rows if rows is None else rows,frames=self.frames)
    def reject(self,mutate):
        rows=copy.deepcopy(self.rows);mutate(rows)
        with self.assertRaises(ValueError):self.valid(rows)
    def test_complete_tail_null_and_receipt(self):
        groups=self.valid()
        f=groups["synthetic","FILE"]
        self.assertEqual([r["frameCount"] for r in f if r["kind"]=="push"],[1600,1])
        self.assertEqual(sc.units("FILE",f),[("test",0,.1,False)])
        rec=sc.receipt(f)
        self.assertIsNone(rec["calls"][0]["rawSha256"])
        self.assertIsNone(rec["calls"][1]["rawSha256"])
        self.assertEqual(rec["calls"][3]["rawSha256"],sc.sha(f[3]["raw"].encode()))
    def test_missing_and_extra_null_or_void_void_calls(self):
        self.reject(lambda a:a.pop(1))
        self.reject(lambda a:a.insert(1,copy.deepcopy(a[1])))
        self.reject(lambda a:a.pop(0))
        self.reject(lambda a:a.append(copy.deepcopy(a[-1])))
        self.reject(lambda a:a.__setitem__(slice(0,2),a[0:2][::-1]))
    def test_frame_phase_order_index_type_mutations(self):
        for key,value in (("frameStart",1),("frameCount",0),("frameEnd",1599),
                          ("phase","finish"),("call",True),("schema",True),("kind","next"),("fixture","other")):
            with self.subTest(key=key):self.reject(lambda a:a[0].__setitem__(key,value))
        self.reject(lambda a:a[2].__setitem__("frameCount",2))
        self.reject(lambda a:a[3].__setitem__("phase","finish"))
    def test_null_vs_empty_and_raw_malformed(self):
        self.reject(lambda a:a[0].__setitem__("raw","[]"))
        self.reject(lambda a:a[1].__setitem__("raw","[]"))
        live=next(i for i,r in enumerate(self.rows) if r["mode"]=="LIVE")
        self.reject(lambda a:a[live].__setitem__("raw",None))
        self.reject(lambda a:a[live].__setitem__("raw","[{\"type\":\"partial\",\"open\":[],\"tail\":[],\"x\":1e999}]"))
        self.reject(lambda a:a[3].__setitem__("raw",'[{"text":"test","text":"duplicate","start":0,"end":0.1}]'))
        self.reject(lambda a:a[3].__setitem__("raw",'[{"text":"test","start":2,"end":1}]'))
        self.reject(lambda a:a[3].__setitem__("raw",'[{"text":"test","start":0,"end":1,"join":1}]'))
    def test_same_final_different_raw_packet_digest(self):
        groups=self.valid();f=groups["synthetic","FILE"]
        mutant=copy.deepcopy(f);mutant[3]["raw"]='[ {"text":"test","start":0,"end":0.1} ]'
        self.assertEqual(sc.units("FILE",f),sc.units("FILE",mutant))
        self.assertNotEqual(sc.receipt(f)["scheduleRawSha256"],sc.receipt(mutant)["scheduleRawSha256"])
    def test_strict_json_duplicate_nonfinite(self):
        for text in ('{"x":1,"x":2}','{"x":{"y":1,"y":2}}','{"x":1e999}','{"x":NaN}'):
            with self.assertRaises(ValueError):sc.strict_json(text)
    def test_exact_difference_classification_and_json_types(self):
        base=[("a",0,.1,False),("b",.1,.2,False)]
        changed=[("a",0,.1,True),("c",.1,.24,False),("d",.24,.3,False)]
        self.assertEqual(sc.final_differences(base,changed),[
            {"index":0,"kinds":["join"]},{"index":1,"kinds":["text","timing"]},
            {"index":2,"kinds":["unit_count"]}])
        self.assertFalse(sc.json_equal({"x":True},{"x":1}))
        self.assertTrue(sc.json_equal({"x":1.0},{"x":1}))
    def test_seal_requires_observed_input_evidence(self):
        with tempfile.TemporaryDirectory() as tmp:
            d=Path(tmp);t=d/"trace";artifact=d/"artifact";out=d/"manifest"
            t.write_bytes(b"".join(sc.canonical(x)+b"\n" for x in synthetic()))
            artifact.write_bytes(b"synthetic artifact")
            base=[sys.executable,str(sc.ROOT/"seal-trace.py"),"--trace",str(t),"--artifact",str(artifact),
                  "--role","jni","--run-id","synthetic-run","--device-id","opaque","--arch","arm64-v8a",
                  "--page-size","16384","--output",str(out)]
            marker=t.with_name(t.name+".retrieval-error")
            marker.write_text("interrupted")
            r=subprocess.run([*base,"--kind","synthetic"],capture_output=True,text=True)
            self.assertNotEqual(r.returncode,0);self.assertFalse(out.exists())
            marker.unlink()
            r=subprocess.run([*base,"--kind","observed"],capture_output=True,text=True)
            self.assertNotEqual(r.returncode,0);self.assertFalse(out.exists())
            r=subprocess.run([*base,"--kind","synthetic"],capture_output=True,text=True)
            self.assertEqual(r.returncode,0,r.stderr)
            self.assertEqual(json.loads(out.read_text())["kind"],"synthetic")
            self.assertEqual(json.loads(out.read_text())["traceSha256"],sc.sha(t.read_bytes()))
    def test_event_grammar_and_duration(self):
        for raw in ('[{"type":"eou"}]',
                    '[{"type":"eou","at":-1,"p":9}]',
                    '[{"type":"eou","at":true,"p":"bad"}]',
                    '[{"type":"eou","at":0,"p":1.01}]',
                    '[{"type":"eou","at":0,"p":-0.01}]',
                    '[{"type":"eou","at":1e100,"p":0.5}]',
                    '[{"type":"eou","at":4611686018427388,"p":0.5}]'):
            with self.subTest(raw=raw),self.assertRaises(ValueError):sc.packet("LIVE",raw)
        for raw in ('[{"text":"test","start":0,"end":1e100}]',
                    '[{"text":"test","start":4611686018427388,"end":4611686018427388}]'):
            with self.subTest(raw=raw),self.assertRaises(ValueError):sc.packet("FILE",raw)
        self.assertEqual(sc.packet("FILE",'[{"text":"","start":0,"end":0}]')[0]["text"],"")
        for p in (0,1):
            self.assertEqual(sc.packet("LIVE",json.dumps([dict(type="eou",at=4611686018427387,p=p)]))[0]["p"],p)
    def test_default_packet_budgets(self):
        def encoded(value):return sc.canonical(value).decode()
        def nested(n):return '[{"type":"eou","at":0,"p":0,"unknown":'+'['*n+'0'+']'*n+'}]'
        self.assertIsNotNone(sc.packet("LIVE",nested(sc.MAX_DEPTH-2)))
        for n in (sc.MAX_DEPTH-1,3000):
            with self.subTest(n=n),self.assertRaises(ValueError):sc.packet("LIVE",nested(n))
        eou=dict(type="eou",at=0,p=1)
        self.assertEqual(len(sc.packet("LIVE",encoded([eou]*sc.MAX_EVENTS))),sc.MAX_EVENTS)
        with self.assertRaises(ValueError):sc.packet("LIVE",encoded([eou]*(sc.MAX_EVENTS+1)))
        unit=dict(text="",start=0,end=0)
        self.assertEqual(len(sc.packet("FILE",encoded([unit]*sc.MAX_UNITS))),sc.MAX_UNITS)
        with self.assertRaises(ValueError):sc.packet("FILE",encoded([unit]*(sc.MAX_UNITS+1)))
        # Aggregate budget across both partial arrays and another event.
        with self.assertRaises(ValueError):sc.packet("LIVE",encoded([
            dict(type="partial",open=[unit]*(sc.MAX_UNITS//2+1),tail=[unit]*(sc.MAX_UNITS//2))]))
        text="😀"*(sc.MAX_TEXT_CHARS//2)
        u=dict(text=text,start=0,end=0)
        self.assertEqual(sc.packet("FILE",encoded([u]))[0]["text"],text)
        with self.assertRaises(ValueError):sc.packet("LIVE",encoded([
            dict(type="partial",open=[u],tail=[dict(text="x",start=0,end=0)])]))
        with self.assertRaises(ValueError):sc.packet("LIVE",encoded([
            dict(type="partial",open=[u],tail=[]),dict(type="commit",words=[dict(text="x",start=0,end=0)])]))
        self.assertEqual(sc.packet("LIVE",'[{"type":"eou","at":0,"p":1,"unknown":"[[{\\\""}]')[0]["p"],1)
    def test_matching_malformed_formal_triples_are_invalid(self):
        with tempfile.TemporaryDirectory() as tmp:
            d=Path(tmp)
            for raw in ('[{"type":"eou"}]',
                        '[{"type":"eou","at":-1,"p":9}]',
                        '[{"type":"eou","at":true,"p":"bad"}]',
                        '[{"type":"eou","at":0,"p":0,"x":'+'['*3000+'0'+']'*3000+'}]'):
                with self.subTest(raw=raw[:80]):
                    rows=synthetic()
                    idx=next(i for i,r in enumerate(rows) if r["mode"]=="LIVE")
                    rows[idx]["raw"]=raw
                    data=b"".join(sc.canonical(r)+b"\n" for r in rows)
                    cmd=[sys.executable,str(sc.ROOT/"strict_compare.py")]
                    receipt=d/"receipt.json"
                    for role,device in (("jni","device"),("direct","device"),("mac","other")):
                        t=d/(role+".jsonl");m=d/(role+".json");a=d/(role+".artifact")
                        t.write_bytes(data);a.write_bytes(role.encode())
                        m.write_bytes(sc.canonical(dict(schema=2,role=role,runId=role,deviceId=device,
                            arch="synthetic",pageSize=16384,abi=10,kind="synthetic",inputs=sc.INPUTS,
                            artifactSha256=sc.sha(a.read_bytes()),traceSha256=sc.sha(data))))
                        cmd.extend(["--"+role,str(t),str(m),str(a)])
                    r=subprocess.run([*cmd,"--receipt",str(receipt)],capture_output=True,text=True)
                    self.assertEqual(r.returncode,2,r.stdout+r.stderr)
                    self.assertIn("INVALID_EVIDENCE:",r.stdout)
                    self.assertNotIn("FORMAL_COMPARISON=PASS",r.stdout);self.assertFalse(receipt.exists())
    def test_historical_does_not_upgrade_to_formal(self):
        p=subprocess.run([sys.executable,str(sc.ROOT/"strict_compare.py"),"--historical"],capture_output=True,text=True)
        self.assertEqual(p.returncode,2)
        self.assertIn("HISTORICAL_SAME_DEVICE_AVAILABLE=PASS",p.stdout)
        self.assertIn("HISTORICAL_FULL_DIRECT_FILE_SCHEDULE=NOT_MEASURED",p.stdout)
        self.assertIn("STRICT_MAC_FINAL=FAIL",p.stdout)
        self.assertEqual(p.stdout.count('"crossHostFinalExact": false'),4)
        self.assertIn("FORMAL_ACCEPTANCE=INCOMPLETE_HISTORICAL",p.stdout)
    def test_formal_provenance_and_cross_host_mutation(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory=Path(tmp)
            triples=[]
            rows=synthetic()
            def write(role,rs,device):
                t=directory/(role+".jsonl");m=directory/(role+".json");a=directory/(role+".artifact")
                data=b"".join(sc.canonical(x)+b"\n" for x in rs);t.write_bytes(data)
                a.write_bytes(("synthetic "+role).encode())
                meta=dict(schema=2,role=role,runId=role,deviceId=device,arch="synthetic",
                          pageSize=16384,abi=10,kind="synthetic",inputs=sc.INPUTS,
                          artifactSha256=sc.sha(a.read_bytes()),traceSha256=sc.sha(data))
                m.write_bytes(sc.canonical(meta));return (t,m,a)
            for role,device in (("jni","device"),("direct","device"),("mac","other")):
                triples.extend(["--"+role,*map(str,write(role,rows,device))])
            cmd=[sys.executable,str(sc.ROOT/"strict_compare.py"),*triples]
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,0,result.stdout)
            self.assertIn("RUNTIME_ACCEPTANCE=NOT_ACTUAL_SYNTHETIC",result.stdout)
            # Distinct valid LIVE partial, same final: a same-device raw
            # mismatch must fail despite unchanged cross-host final.
            partial=copy.deepcopy(rows)
            first=next(i for i,r in enumerate(partial) if r["mode"]=="LIVE" and r["kind"]=="push")
            partial[first]["raw"]='[{"type":"partial","open":[],"tail":[]}]'
            write("direct",partial,"device")
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,1)
            self.assertIn("SAME_DEVICE_FULL_SCHEDULE_PARSED=FAIL",result.stdout)
            self.assertIn("STRICT_MAC_FINAL=PASS",result.stdout)
            write("direct",rows,"device")
            mutated=copy.deepcopy(rows)
            idx=next(i for i,r in enumerate(mutated) if r["mode"]=="LIVE" and r["kind"]=="finish")
            mutated[idx]["raw"]=mutated[idx]["raw"].replace("test","other")
            write("mac",mutated,"other")
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,1);self.assertIn("STRICT_MAC_FINAL=FAIL",result.stdout)
            self.assertIn('"kinds": ["text"]',result.stdout)
            # A changed raw trace with unchanged manifest must fail provenance.
            (directory/"jni.jsonl").write_bytes((directory/"jni.jsonl").read_bytes()+b"\n")
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,2);self.assertIn("trace digest mismatch",result.stdout)
            write("jni",rows,"different")
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,2);self.assertIn("same-device provenance mismatch",result.stdout)
            write("jni",rows,"device")
            marker=directory/"jni.jsonl.retrieval-error"
            marker.write_text("interrupted")
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,2);self.assertIn("trace retrieval failed",result.stdout)
            marker.unlink()
            (directory/"jni.artifact").write_bytes(b"mutant")
            result=subprocess.run(cmd,capture_output=True,text=True)
            self.assertEqual(result.returncode,2);self.assertIn("digest mismatch",result.stdout)
if __name__=="__main__":unittest.main()
