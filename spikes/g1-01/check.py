#!/usr/bin/env python3
"""Regression sanity: inspect raw C events without inventing exact model accuracy thresholds."""
import json, math, sys, collections
from pathlib import Path
root=Path(__file__).resolve().parents[2]
fixture=json.loads((root/"tests/fixtures/manifest.json").read_text())
frames={s["id"]:s["pcm"]["frames"] for s in fixture["speech"]}
frames["silence"]=fixture["silence"]["pcm"]["frames"]
frames["en-repeat"]=frames["en"]*4+frames["silence"]*3
def check(folder):
    for name,n in frames.items():
        rows=[json.loads(s) for s in (folder/(name+".jsonl")).read_text().splitlines()]
        assert rows[0]["version"]==10
        assert rows[-1]["kind"]=="rss" and rows[-1]["peak_bytes"]>0
        baseline=None
        for round in range(3):
            found=[r for r in rows if r.get("round")==round]
            lids=[r for r in found if r["kind"]=="lid"]; assert len(lids)==1
            lid=lids[0]; assert 0<=lid["confidence"]<=1
            assert lid["rc"]==(0 if name=="silence" else 1)
            assert lid["language"]=={"zh":"zh-Hans","en":"en","yue":"yue","silence":"","en-repeat":"en"}[name]
            f=[w for r in found if r["kind"].startswith("file_") for w in r["data"]]
            events=[e for r in found if r["kind"].startswith("session_") for e in r["data"]]
            finish=[r for r in found if r["kind"]=="session_finish"]
            assert len(finish)==1 and finish[0]["frame"]==n
            words=[]
            for e in events:
                assert e["type"] in ("partial","commit","replace","eou")
                if e["type"]=="commit": words+=e["words"]
                if e["type"]=="replace": words=e["words"]
            assert bool(f)==bool(words)==(name!="silence")
            if round==0: baseline=(f,words)
            if round==1: assert (f,words)==baseline, "same-configuration final words drift"
            for group in (f,words):
                for w in group:
                    assert isinstance(w["text"],str)
                    start,end=w["start"],w["end"]
                    assert math.isfinite(start) and math.isfinite(end) and 0<=start<=end<=n/16000+1e-9
            metrics={r["name"]:r["seconds"] for r in found if r["kind"]=="metric"}
            assert all(metrics[k]>0 for k in ("file","session","lid"))
            print(name,round,collections.Counter(e["type"] for e in events),lid["language"],lid["confidence"],"RTF",round_float(metrics["file"]/(n/16000)),round_float(metrics["session"]/(n/16000)))
            if name=="en-repeat" and round==2: assert any(e["type"]=="replace" for e in events)
def round_float(value):return f"{value:.4f}"
if __name__=="__main__":check(Path(sys.argv[1]) if len(sys.argv)>1 else Path(__file__).with_name("results"))
