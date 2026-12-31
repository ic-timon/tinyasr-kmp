"""Deterministic historical quality diagnostics; no device or acceptance."""
import copy
import json
import itertools
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch

import quality_diagnostics as q
import strict_compare as sc


def unit(text,start=0,end=1,join=False):
    return (text,start,end,join)


def packet(events,frame=1600,phase="input"):
    return dict(raw=json.dumps(events,ensure_ascii=False),frameEnd=frame,phase=phase)


def word(text,start=0,end=1):
    return dict(text=text,start=start,end=end)


class QualityTest(unittest.TestCase):
    def test_normalization_explicit_no_cjk_conversion(self):
        self.assertEqual(q.tokens("Hello, Ｗｏｒｌｄ! DON’T; 42","WER"),
                         ["hello","world","don","t","42"])
        self.assertEqual(q.tokens("他稱，ＷｉＦｉ 門 鈴！","CER"),list("他稱wifi門鈴"))
        self.assertNotEqual(q.tokens("乾濕","CER"),q.tokens("干湿","CER"))
        self.assertNotEqual(q.tokens("咖哩","CER"),q.tokens("揀呢","CER"))
        self.assertEqual(q.metric_pair("你好","你好","zh-Hans")["WER"],"NOT_APPLICABLE")
        self.assertEqual(q.raw_text([unit("word"),unit(",",join=True),unit("next")]),"word, next")

    def test_word_edits_and_empty_denominator(self):
        a=q.score("one two three four","one too four five","WER")
        self.assertEqual((a["substitutions"],a["deletions"],a["insertions"],a["errors"],a["referenceTokens"]),
                         (1,1,1,3,4))
        self.assertEqual(a["rate"],.75)
        b=q.score("","unwanted words","WER")
        self.assertIsNone(b["rate"]);self.assertEqual(b["insertions"],2)
        self.assertEqual(q.score("","", "CER")["errors"],0)
        self.assertEqual(q.score("test","", "WER")["deletions"],1)

    def test_align_repeated_tokens_deterministic_and_budgeted(self):
        r,h=list("aba"),list("baa")
        result=q.align(r,h)
        self.assertEqual(result,q.align(r,h))
        self.assertEqual(q.counts(result,len(r))["errors"],2)
        with patch.object(q,"MAX_CELLS",3),self.assertRaises(ValueError):q.align(r,h)

    def test_minimum_distance_exhaustive_small_sequences(self):
        seqs=[list(x) for n in range(5) for x in itertools.product("ab",repeat=n)]
        def ordinary(r,h):
            row=list(range(len(h)+1))
            for i,x in enumerate(r,1):
                prev=row
                row=[i]
                for j,y in enumerate(h,1):
                    row.append(min(prev[j-1]+(x!=y),prev[j]+1,row[j-1]+1))
            return row[-1]
        for r,h in itertools.product(seqs,repeat=2):
            a=q.align(r,h)
            self.assertEqual(q.counts(a,len(r))["errors"],ordinary(r,h))
            self.assertEqual([r[i] for _,i,_ in a if i is not None],r)
            self.assertEqual([h[j] for _,_,j in a if j is not None],h)

    def test_silence_transient_hallucination_not_hidden_by_empty_final(self):
        g=[packet([dict(type="partial",open=[word("noise")],tail=[])]),
           packet([dict(type="partial",open=[],tail=[])],phase="finish")]
        observation=q.silence_observation("LIVE",g,[],"")
        self.assertFalse(observation["finalUnexpectedUnit"])
        self.assertTrue(observation["anyUnexpectedUnit"])
        self.assertEqual(observation["liveEvents"]["rawTextBearingEvents"],1)
        self.assertTrue(observation["anyRawText"])
        self.assertTrue(observation["anyNormalizedText"])

    def test_silence_empty_punctuation_and_denominators(self):
        for text,raw,normalized in (("",False,False),("!",True,False),("noise",True,True)):
            g=[packet([dict(type="partial",open=[word(text)],tail=[])]),
               packet([dict(type="partial",open=[],tail=[])],phase="finish")]
            with self.subTest(text=text):
                obs=q.silence_observation("LIVE",g,[unit(text)],text)
                self.assertTrue(obs["anyUnexpectedUnit"])
                self.assertEqual(obs["finalRawText"],raw)
                self.assertEqual(obs["finalNormalizedText"],normalized)
                self.assertEqual(obs["anyRawText"],raw)
                self.assertEqual(obs["anyNormalizedText"],normalized)
                self.assertEqual(obs["livePartialEvents"]["unitBearingEvents"],1)
                self.assertEqual(obs["livePartialEvents"]["rawTextBearingEvents"],int(raw))
                self.assertEqual(obs["livePartialEvents"]["normalizedTextBearingEvents"],int(normalized))
        zero=q.silence_aggregate([])["LIVE"]["androidJni"]
        self.assertEqual(zero["noSpeechClips"],0)
        self.assertEqual(zero["durationSeconds"],0)
        self.assertTrue(all(x["rate"] is None for x in zero["clipCountsAndRates"].values()))

    def test_bidirectional_coverage_insertion_heavy_and_zero(self):
        a=q.align_units([unit("a")],[unit("a")]+[unit("extra")]*99)["exactTextUnitCoverage"]
        self.assertEqual(a,dict(exactPairs=1,referenceCount=1,hypothesisCount=100,
                                referenceCoverage=1,hypothesisCoverage=.01))
        b=q.align_units([], [unit("x")])["exactTextUnitCoverage"]
        self.assertIsNone(b["referenceCoverage"]);self.assertEqual(b["hypothesisCoverage"],0)
        c=q.align_units([], [])["exactTextUnitCoverage"]
        self.assertIsNone(c["referenceCoverage"]);self.assertIsNone(c["hypothesisCoverage"])

    def test_partial_coverage_includes_unmatched_events_and_units(self):
        r=[packet([dict(type="partial",open=[word("a")],tail=[])],frame=1600),
           packet([dict(type="partial",open=[word("gone"),word("gone2")],tail=[])],frame=3200),
           packet([],frame=4800,phase="finish")]
        h=[packet([dict(type="partial",open=[word("a"),word("extra")],tail=[])],frame=1600),
           packet([dict(type="partial",open=[word("new")]*4,tail=[])],frame=4800),
           packet([],frame=4800,phase="finish")]
        d=q.event_diagnostics(r,h)
        self.assertEqual(d["partialEventCoverage"],q.coverage(1,2,2))
        self.assertEqual(d["partialExactTextUnitCoverage"],q.coverage(1,3,6))
        self.assertEqual(d["partialUnitsWithinMatchedEvents"],
                         dict(referenceUnits=1,hypothesisUnits=2,matches=1,substitutions=0,deletions=0,insertions=1))
        self.assertEqual(d["partialUnitsInUnmatchedEvents"],dict(reference=2,hypothesis=4))
        self.assertEqual(d["partialMatchedEndpointTiming"]["count"],2)

    def test_unit_alignment_does_not_mask_unpaired_or_substitution(self):
        r=[unit("a",0,.2),unit("b",.2,.4),unit("c",.4,.6),unit("d",.6,1)]
        h=[unit("a",0,.24,True),unit("B",.3,.5),unit("d",.6,1),unit("extra",1,1.2)]
        a=q.align_units(r,h)
        self.assertEqual((a["substitutions"],a["deletions"],a["insertions"]),(1,1,1))
        self.assertEqual(a["matchedEndpointTiming"]["count"],4)
        self.assertEqual(a["matchedEndpointTiming"]["maxMs"],40)
        self.assertEqual(a["substitutedEndpointTimingSeparate"]["count"],2)
        self.assertEqual(a["substitutedEndpointTimingSeparate"]["maxMs"],100)
        self.assertEqual(a["unpairedTimingNotMeasured"],2)
        self.assertEqual(a["joinChanges"],1)
        only=q.align_units([unit("咖喱")],[unit("揀呢")])
        self.assertIsNone(only["matchedEndpointTiming"]["maxMs"])
        self.assertEqual(only["substitutedEndpointTimingSeparate"]["maxMs"],0)
        self.assertEqual(only["substitutions"],1)

    def test_reject_bad_timing_or_shape(self):
        for malformed in ([("x",0,1)], [("x",0,None,False)], [("x",True,1,False)],
                          [("x",2,1,False)], [("x",0,float("inf"),False)],
                          [("x",0,1,1)], [("x",0,1e100,False)]):
            with self.subTest(malformed=malformed),self.assertRaises(ValueError):
                q.align_units(malformed,[unit("x")])

    def test_event_order_partial_and_tail_diagnostics(self):
        a=[packet([dict(type="partial",open=[word("a",0,.2)],tail=[]),
                   dict(type="eou",at=.2,p=.9)]),
           packet([dict(type="commit",words=[word("a")])],phase="finish")]
        b=copy.deepcopy(a)
        b[0]=packet([dict(type="partial",open=[word("a",0,.36)],tail=[]),
                     dict(type="eou",at=.24,p=.8)])
        d=q.event_diagnostics(a,b)
        self.assertTrue(d["orderedTypeFrameOrdinalExact"])
        self.assertEqual(d["partialMatchedEndpointTiming"]["maxMs"],160)
        self.assertEqual(d["matchedEouTimeDelta"]["maxMs"],40)
        self.assertAlmostEqual(d["matchedEouProbabilityMaxDelta"],.1)
        self.assertTrue(d["finishPacketExact"])
        b[0]=packet([dict(type="eou",at=.24,p=.8),
                     dict(type="partial",open=[word("a",0,.36)],tail=[])])
        d=q.event_diagnostics(a,b)
        self.assertFalse(d["orderedTypeFrameOrdinalExact"])
        self.assertGreater(d["orderedAlignment"]["errors"],0)
        b[-1]=packet([dict(type="replace",words=[word("b")])],phase="finish")
        self.assertFalse(q.event_diagnostics(a,b)["finishPacketExact"])
        b[-1]=dict(raw=None,phase="finish",frameEnd=1600)
        with self.assertRaises(ValueError):q.event_diagnostics(a,b)

    def test_provenance_reject_modified_checksum_trace_manifest_or_marker(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest=Path(tmp);shutil.copytree(q.ROOT/"results",dest/"results")
            p=dest/"results"
            mac=q.ROOT.parent/"g1-01/results"
            manifest=q.REPO/"tests/fixtures/manifest.json"
            q.historical_inputs(p,mac,manifest)
            for name in ("SHA256SUMS","raw-events.jsonl","runtime-report.txt","direct-c-yue.jsonl"):
                path=p/name; original=path.read_bytes();path.write_bytes(original+b"\n")
                with self.subTest(name=name),self.assertRaises(ValueError):
                    q.historical_inputs(p,mac,manifest)
                path.write_bytes(original)
            marker=p/"raw-events.jsonl.retrieval-error";marker.write_text("interrupted")
            with self.assertRaises(ValueError):q.historical_inputs(p,mac,manifest)
            marker.unlink()
            wrong=dest/"manifest.json";wrong.write_bytes(manifest.read_bytes()+b"\n")
            with self.assertRaises(ValueError):q.historical_inputs(p,mac,wrong)

    def test_actual_historical_cases_metrics_and_scope(self):
        a=q.historical_report();b=q.historical_report()
        self.assertEqual(a,b)
        self.assertEqual(a["kind"],"HISTORICAL_DRAFT_DIAGNOSTICS_ONLY")
        self.assertEqual(a["sameDeviceFullV2"],"NOT_MEASURED")
        self.assertEqual(a["historicalStrictMacFinal"],"FAIL")
        self.assertEqual(len(a["cases"]),10)
        cases={(x["case"],x["mode"]):x for x in a["cases"]}
        for row in cases.values():
            self.assertTrue(row["sameDeviceAvailableNonNullExact"])
            self.assertTrue(row["sameDeviceFinalExact"])
        en=cases["en","FILE"]; yue=cases["yue","LIVE"]; repeat=cases["en-repeat","LIVE"]
        self.assertEqual(en["humanScores"]["androidJni"]["WER"]["errors"],1)
        self.assertEqual(en["humanScores"]["androidJni"]["WER"]["referenceTokens"],17)
        self.assertEqual(en["crossHostFinalUnitAlignment"]["matchedEndpointTiming"]["maxMs"],40)
        self.assertEqual(yue["humanScores"]["androidJni"]["CER"]["errors"],3)
        self.assertEqual(yue["humanScores"]["macC"]["CER"]["errors"],2)
        self.assertEqual(yue["macReferenceScores"]["CER"]["errors"],2)
        self.assertEqual(yue["crossHostFinalUnitAlignment"]["substitutions"],1)
        self.assertIsNone(yue["crossHostFinalUnitAlignment"]["matchedEndpointTiming"]["maxMs"])
        self.assertFalse(yue["historicalStrictMacFinalExact"])
        self.assertEqual(repeat["eventDiagnostics"]["partialMatchedEndpointTiming"]["maxMs"],160)
        self.assertTrue(repeat["eventDiagnostics"]["orderedTypeFrameOrdinalExact"])
        self.assertEqual(repeat["eventDiagnostics"]["matchedEouProbabilityMaxDelta"],.011)
        self.assertEqual(repeat["humanScores"]["androidJni"]["WER"]["errors"],4)
        self.assertTrue(all(x["cases"]==x["macroCases"]==1
                            for x in a["perLanguageConditionHuman"]+a["perLanguageConditionCrossHost"]))
        for mode in a["silenceByModeAndRole"].values():
            for value in mode.values():
                self.assertEqual((value["noSpeechClips"],value["noSpeechFrames"],value["durationSeconds"]),(1,32000,2.0))
                self.assertTrue(all(v==dict(clips=0,rate=0) for v in value["clipCountsAndRates"].values()))
        self.assertEqual(cases["silence","LIVE"]["humanTiming"],"NOT_MEASURED")


if __name__=="__main__":
    unittest.main()
