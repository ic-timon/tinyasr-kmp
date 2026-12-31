#!/usr/bin/env python3
"""Draft offline quality diagnostics for fixed historical #67 evidence only.

No acceptance or generic device evidence admission. Exact full V2 comparator
is unchanged. Output includes licensed transcription derivatives (see NOTICE).
"""
import argparse
from collections import Counter
from decimal import Decimal
import json
from pathlib import Path
import unicodedata

import strict_compare as sc
from validation_inputs import PINNED, verified_bytes

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent.parent
HISTORICAL_SUMS = "875ab05f0d533c3216a660e55acfc1fcec531b015a2e43c97e60f4712ccb5f04"
FIXTURE_MANIFEST = "726cc53b4ed91046bc2569f847d282bacda60217e1aae4419dccade8392eccfc"
LANG = {"en": "en", "zh": "zh-Hans", "yue": "yue", "silence": None, "en-repeat": "en"}
MAX_CELLS = 1_000_000
MAX_TOKENS = 4096


def require(ok, why):
    if not ok:
        raise ValueError(why)


def tokens(text, metric):
    """NFKC/casefold; punctuation is boundary in WER, dropped in CER."""
    require(type(text) is str and metric in ("WER", "CER"), "invalid scoring input")
    value = unicodedata.normalize("NFKC", unicodedata.normalize("NFKC", text).casefold())
    # No translation, number spelling, synonym or Han conversion. Keep
    # non-punctuation symbols and combining characters, not just letters.
    value = "".join(" " if unicodedata.category(c).startswith("P") or c.isspace()
                    else c for c in value)
    return value.split() if metric == "WER" else [c for c in value if not c.isspace()]


def align(ref, hyp):
    """Min edits, then maximize exact matches, then M/S/D/I tie order."""
    n, m = len(ref), len(hyp)
    require(n <= MAX_TOKENS and m <= MAX_TOKENS and (n+1)*(m+1) <= MAX_CELLS,
            "alignment exceeds draft diagnostic budget")
    # Integer encoding: edits * weight - matches. Weight dominates
    # all possible tie-break matches, so minimum edit distance stays exact.
    weight=max(n,m)+1
    matrix = [[j*weight for j in range(m+1)]]
    for i in range(1,n+1):
        row=[i*weight]+[0]*m
        for j in range(1,m+1):
            diagonal=-1 if ref[i-1]==hyp[j-1] else weight
            row[j]=min(matrix[i-1][j-1]+diagonal,matrix[i-1][j]+weight,row[j-1]+weight)
        matrix.append(row)
    out=[]; i,j=n,m
    while i or j:
        cost=matrix[i][j]
        if i and j and ref[i-1]==hyp[j-1] and cost==matrix[i-1][j-1]-1:
            out.append(("M",i-1,j-1));i-=1;j-=1
        elif i and j and cost==matrix[i-1][j-1]+weight:
            out.append(("S",i-1,j-1));i-=1;j-=1
        elif i and cost==matrix[i-1][j]+weight:
            out.append(("D",i-1,None));i-=1
        else:
            require(j and cost==matrix[i][j-1]+weight,"edit alignment invariant")
            out.append(("I",None,j-1));j-=1
    return list(reversed(out))


def counts(alignment, n):
    c=Counter(op for op,_,_ in alignment)
    errors=c["S"]+c["D"]+c["I"]
    return dict(referenceTokens=n, hypothesisTokens=c["M"]+c["S"]+c["I"], matches=c["M"], substitutions=c["S"], deletions=c["D"],
                insertions=c["I"], errors=errors, rate=errors/n if n else None)


def score(reference, hypothesis, metric):
    r,h=tokens(reference,metric),tokens(hypothesis,metric)
    a=align(r,h)
    return {**counts(a,len(r)), "referenceNormalized":r, "hypothesisNormalized":h,
            "edits":[dict(op=op, referenceIndex=i, hypothesisIndex=j,
                          reference=r[i] if i is not None else None,
                          hypothesis=h[j] if j is not None else None)
                     for op,i,j in a if op!="M"]}


def validate_units(units):
    require(type(units) is list and len(units)<=MAX_TOKENS, "invalid unit sequence")
    for u in units:
        require(type(u) in (tuple,list) and len(u)==4 and type(u[3]) is bool,
                "invalid timed unit shape")
        sc.validate_unit(dict(text=u[0],start=u[1],end=u[2],join=u[3]))


def raw_text(units):
    validate_units(units)
    return "".join(("" if i==0 or u[3] else " ")+u[0] for i,u in enumerate(units))


def delta_ms(a,b):
    require(sc.finite_time(a) and sc.finite_time(b),"missing/invalid timing")
    return float(abs(Decimal(str(a))-Decimal(str(b)))*1000)


def summary(values):
    if not values:
        return dict(count=0, p50Ms=None,p95Ms=None,maxMs=None)
    v=sorted(values)
    # Nearest rank, no interpolation/rounding into apparent matches.
    return dict(count=len(v),p50Ms=v[(len(v)+1)//2-1],
                p95Ms=v[(95*len(v)+99)//100-1],maxMs=v[-1])


def coverage(matches, reference_count, hypothesis_count):
    require(0<=matches<=min(reference_count,hypothesis_count),"invalid match coverage")
    return dict(exactPairs=matches,referenceCount=reference_count,hypothesisCount=hypothesis_count,
                referenceCoverage=matches/reference_count if reference_count else None,
                hypothesisCoverage=matches/hypothesis_count if hypothesis_count else None)


def align_units(reference,hypothesis):
    """Exact raw-unit text alignment. Do not score unmatched timing as zero."""
    validate_units(reference);validate_units(hypothesis)
    a=align([u[0] for u in reference],[u[0] for u in hypothesis])
    differences=[]; matched=[]; substituted=[]; join_changes=0
    for op,i,j in a:
        ref=reference[i] if i is not None else None
        hyp=hypothesis[j] if j is not None else None
        pair=dict(op=op,referenceIndex=i,hypothesisIndex=j,reference=ref,hypothesis=hyp)
        if ref is not None and hyp is not None:
            start,end=delta_ms(ref[1],hyp[1]),delta_ms(ref[2],hyp[2])
            pair.update(startDeltaMs=start,endDeltaMs=end,joinChanged=ref[3]!=hyp[3])
            join_changes+=pair["joinChanged"]
            (matched if op=="M" else substituted).extend([start,end])
            if op=="M" and not start and not end and not pair["joinChanged"]:
                continue
        differences.append(pair)
    return {**counts(a,len(reference)), "referenceUnits":len(reference),
            "hypothesisUnits":len(hypothesis),
            "exactTextUnitCoverage":coverage(sum(op=="M" for op,_,_ in a),len(reference),len(hypothesis)),
            "matchedEndpointTiming":summary(matched),
            "substitutedEndpointTimingSeparate":summary(substituted),
            "unpairedTimingNotMeasured":sum(op in ("D","I") for op,_,_ in a),
            "joinChanges":join_changes,"differences":differences}


def typed_units(items):
    for item in items:
        sc.validate_unit(item)
    return [(x["text"],x["start"],x["end"],x.get("join",False)) for x in items]


def events(group):
    out=[]
    for row in group:
        packet=sc.packet("LIVE",row["raw"])
        require(packet is not None,"missing LIVE packet")
        for i,e in enumerate(packet):
            out.append((row["phase"],row["frameEnd"],i,e))
    return out


def event_diagnostics(reference,hypothesis):
    r,h=events(reference),events(hypothesis)
    key=lambda e:(e[0],e[1],e[2],e[3]["type"])
    alignment=align([key(x) for x in r],[key(x) for x in h])
    changes=[]; eou_at=[]; eou_prob=[]; partial_matched=[]; partial_substituted=[]
    partial_counts=Counter()
    def partial_totals(seq):
        parts=[x[3] for x in seq if x[3]["type"]=="partial"]
        return len(parts),sum(len(e["open"])+len(e["tail"]) for e in parts)
    ref_partial_events,ref_partial_units=partial_totals(r)
    hyp_partial_events,hyp_partial_units=partial_totals(h)
    def endpoints(detail,op,field):
        vals=[change[k] for change in detail["differences"] if change["op"]==op
              for k in ("startDeltaMs","endDeltaMs")]
        # align_units omits only exact matched entries (two zero endpoints).
        return vals+[0.0]*(detail[field]["count"]-len(vals))
    kinds=("commit","partial","replace","eou")
    def histogram(seq):
        c=Counter(x[3]["type"] for x in seq)
        return {k:c[k] for k in kinds}
    for op,i,j in alignment:
        left=r[i] if i is not None else None
        right=h[j] if j is not None else None
        if op!="M":
            changes.append(dict(op=op,reference=left,hypothesis=right))
            continue
        a,b=left[3],right[3];kind=a["type"]
        exact=sc.json_equal(a,b)
        d=dict(op=op,referenceKey=key(left),hypothesisKey=key(right),kind=kind)
        if kind=="eou":
            at=delta_ms(a["at"],b["at"]); p=float(abs(Decimal(str(a["p"]))-Decimal(str(b["p"]))))
            eou_at.append(at);eou_prob.append(p)
            d.update(atDeltaMs=at,probabilityDelta=p)
        else:
            fields=("open","tail") if kind=="partial" else ("words",)
            details={f:align_units(typed_units(a[f]),typed_units(b[f])) for f in fields}
            if kind=="partial":
                partial_counts["matchedEvents"]+=1
                for detail in details.values():
                    for field in ("matches","substitutions","deletions","insertions",
                                  "referenceUnits","hypothesisUnits"):
                        partial_counts[field]+=detail[field]
                    partial_matched.extend(endpoints(detail,"M","matchedEndpointTiming"))
                    partial_substituted.extend(endpoints(detail,"S","substitutedEndpointTimingSeparate"))
            if not exact:
                d["units"]=details
        if not exact:
            # Include packet payloads even when the known event fields align:
            # unknown JSON fields or lexical differences remain observable.
            d.update(referenceEvent=a,hypothesisEvent=b)
            changes.append(d)
    return {
        "referenceCountByType":histogram(r),"hypothesisCountByType":histogram(h),
        "orderedTypeFrameOrdinalExact":[key(x) for x in r]==[key(x) for x in h],
        "orderedAlignment":counts(alignment,len(r)),"changedEvents":changes,
        "partialEventCoverage":coverage(partial_counts["matchedEvents"],ref_partial_events,hyp_partial_events),
        "partialExactTextUnitCoverage":coverage(partial_counts["matches"],ref_partial_units,hyp_partial_units),
        "partialUnitsWithinMatchedEvents":{k:partial_counts[k] for k in
            ("referenceUnits","hypothesisUnits","matches","substitutions","deletions","insertions")},
        "partialUnitsInUnmatchedEvents":{
            "reference":ref_partial_units-partial_counts["referenceUnits"],
            "hypothesis":hyp_partial_units-partial_counts["hypothesisUnits"]},
        "partialMatchedEndpointTiming":summary(partial_matched),
        "partialSubstitutedEndpointTimingSeparate":summary(partial_substituted),
        "matchedEouTimeDelta":summary(eou_at),"matchedEouProbabilityMaxDelta":max(eou_prob) if eou_prob else None,
        "finishFramePositions":[reference[-1]["frameEnd"],hypothesis[-1]["frameEnd"]],
        "finishPacketExact":sc.json_equal(sc.packet("LIVE",reference[-1]["raw"]),
                                          sc.packet("LIVE",hypothesis[-1]["raw"])),
        "wallClockLatency":"NOT_MEASURED",
    }


def checked_hashes(data):
    result={}
    for line in data.decode("utf-8","strict").splitlines():
        digest,name=line.split()
        require(sc.HEX.fullmatch(digest) and Path(name).name==name and name not in result,
                "invalid duplicate/path checksum")
        result[name]=digest
    return result


def historical_inputs(results=ROOT/"results", mac=ROOT.parent/"g1-01/results",
                      manifest=REPO/"tests/fixtures/manifest.json"):
    sums=checked_hashes(verified_bytes(results/"SHA256SUMS",HISTORICAL_SUMS))
    def observed_bytes(directory,name,digest):
        path=directory/name
        marker=path.with_name(name+".retrieval-error")
        require(not marker.exists() and not marker.is_symlink(),"interrupted trace retrieval")
        return verified_bytes(path,digest)
    observed={name:observed_bytes(results,name,digest) for name,digest in sums.items()}
    corpus=sc.strict_json(verified_bytes(manifest,FIXTURE_MANIFEST).decode())
    # Match actual reported device hashes, not an invented formal V2 manifest.
    report=observed["runtime-report.txt"].decode("utf-8","strict")
    checks={}
    for line in report.splitlines():
        if line.startswith("VERIFIED "):
            _,name,digest=line.split()
            require(name not in checks,"duplicate runtime input hash")
            checks[name]=digest
    require(checks==PINNED and "RUNTIME sku=arm64-v8a api=36 process64=true pageSize=16384" in report
            and "ABI10 packaged Android runtime admitted" in report
            and "ALL_PHASES_COMPLETE mismatchCount=4" in report,"historical provenance mismatch")
    for name,case_names,model_names in (
        ("direct-c-en-device-hashes.txt",("en",),("en-es-it-pt.tzf",)),
        ("direct-c-yue-repeat-device-hashes.txt",("yue","en-repeat"),("en-es-it-pt.tzf","yue.tzf")),
        ("direct-c-zh-silence-device-hashes.txt",("zh","silence"),("en-es-it-pt.tzf","zh.tzf")),
    ):
        wanted={"reference":"9824101814c22be760c30c55728939ef5e43acfc52f96f035cf7ccc2f4f63cd5"}
        for model in (*model_names,"silero_vad.onnx","tinylid.bin","tinypar.tpar"):
            wanted[model]=PINNED["models-粵語🙂/"+model]
        for case in case_names:
            wanted[case+".f32le"]=sc.INPUTS["pcm/"+case+".f32le"]
        require(checked_hashes(observed[name])==wanted,"direct C input provenance mismatch")
    refs={}
    for item in corpus["speech"]:
        case=item["id"];ref=item["reference"]
        require(case in ("en","zh","yue") and case not in refs and item["pcm"]["frames"]==sc.FRAMES[case]
                and item["pcm"]["sha256"]==PINNED["pcm/"+case+".f32le"]
                and item["model"]["language"]==LANG[case],"human transcript fixture mismatch")
        require(sc.sha((ref["raw"]+"\n"+ref["normalized"]+"\n").encode())==ref["utf8_sha256"],
                "human reference hash mismatch")
        refs[case]=ref["raw"]
    require(set(refs)=={"en","zh","yue"} and corpus["silence"]["reference"]["raw"]==""
            and corpus["silence"]["pcm"]["frames"]==sc.FRAMES["silence"]
            and corpus["silence"]["pcm"]["sha256"]==PINNED["pcm/silence.f32le"],"fixture coverage mismatch")
    refs["silence"]="";refs["en-repeat"]=" ".join([refs["en"]]*4)
    jni=sc.validate_trace(sc.read_rows(observed["raw-events.jsonl"]),legacy=True)
    direct={};mac_groups={}
    for case in sc.FRAMES:
        c=observed[f"direct-c-{case}.jsonl"]
        m=observed_bytes(mac,f"{case}.jsonl",PINNED[f"reference/{case}.jsonl"])
        for data in (c,m):
            head=sc.read_rows(data)[0]
            require(head.get("kind")=="abi" and head.get("version")==10,"historical C ABI mismatch")
        for mode in sc.MODES:
            direct[case,mode]=sc.legacy_c(c,case,mode)
            mac_groups[case,mode]=sc.legacy_c(m,case,mode)
    return refs,jni,direct,mac_groups


def available_packets(reference,hypothesis):
    # The historical C FILE stream omits null/void calls. Never infer them.
    r,h=sc.nonnull(reference),sc.nonnull(hypothesis)
    diffs=[]
    for i in range(max(len(r),len(h))):
        a=r[i] if i<len(r) else None
        b=h[i] if i<len(h) else None
        if a!=b:
            equal=(a is not None and b is not None and
                   {k:v for k,v in a.items() if k!="raw"}=={k:v for k,v in b.items() if k!="raw"}
                   and sc.json_equal(sc.packet(a["mode"],a["raw"]),sc.packet(b["mode"],b["raw"])))
            diffs.append(dict(index=i,parsedAndPositionEqual=equal,
                              referenceFrameEnd=a["frameEnd"] if a else None,
                              hypothesisFrameEnd=b["frameEnd"] if b else None,
                              referenceRawSha256=sc.sha(a["raw"].encode()) if a else None,
                              hypothesisRawSha256=sc.sha(b["raw"].encode()) if b else None))
    return dict(referencePackets=len(r),hypothesisPackets=len(h),lexicalAndPositionExact=not diffs,
                parsedAndPositionExact=all(d["parsedAndPositionEqual"] for d in diffs),
                changedPacketSlots=diffs,fullV2="NOT_MEASURED")


def silence_observation(mode,group,units,text):
    validate_units(units)
    def unit_counts(items):
        return dict(unexpectedUnits=len(items),rawNonemptyTextUnits=sum(bool(u[0]) for u in items),
                    normalizedNonemptyTextUnits=sum(bool(tokens(u[0],"CER")) for u in items))
    final=unit_counts(units)
    def live_counts():
        return Counter({k:0 for k in ("unexpectedUnits","rawNonemptyTextUnits",
                     "normalizedNonemptyTextUnits","unitBearingEvents","rawTextBearingEvents",
                     "normalizedTextBearingEvents","eouEvents")})
    live,partial=live_counts(),live_counts()
    if mode=="LIVE":
        for _,_,_,event in events(group):
            kind=event["type"]
            if kind=="eou":
                live["eouEvents"]+=1
                continue
            fields=("open","tail") if kind=="partial" else ("words",)
            counts_=unit_counts([u for f in fields for u in typed_units(event[f])])
            counts_.update(unitBearingEvents=int(counts_["unexpectedUnits"]>0),
                           rawTextBearingEvents=int(counts_["rawNonemptyTextUnits"]>0),
                           normalizedTextBearingEvents=int(counts_["normalizedNonemptyTextUnits"]>0))
            live.update(counts_)
            if kind=="partial":partial.update(counts_)
    return dict(finalUnits=final,rawRenderedTextNonempty=bool(text),
                normalizedRenderedCharacters=len(tokens(text,"CER")),
                liveEvents=dict(live) if mode=="LIVE" else None,
                livePartialEvents=dict(partial) if mode=="LIVE" else None,
                finalUnexpectedUnit=bool(final["unexpectedUnits"]),
                finalRawText=bool(final["rawNonemptyTextUnits"]),
                finalNormalizedText=bool(final["normalizedNonemptyTextUnits"]),
                anyUnexpectedUnit=bool(final["unexpectedUnits"] or live["unexpectedUnits"]),
                anyRawText=bool(final["rawNonemptyTextUnits"] or live["rawNonemptyTextUnits"]),
                anyNormalizedText=bool(final["normalizedNonemptyTextUnits"] or live["normalizedNonemptyTextUnits"]))


def silence_aggregate(rows):
    fields=("finalUnexpectedUnit","finalRawText","finalNormalizedText",
            "anyUnexpectedUnit","anyRawText","anyNormalizedText")
    def one(mode,role):
        selected=[x for x in rows if x["case"]=="silence" and x["mode"]==mode]
        clips=len(selected);frames=sum(x["frames"] for x in selected)
        false_positive={}
        for field in fields:
            count=sum(x["silence"][role][field] for x in selected)
            false_positive[field]=dict(clips=count,rate=count/clips if clips else None)
        return dict(noSpeechClips=clips,noSpeechFrames=frames,durationSeconds=frames/16000,
                    clipCountsAndRates=false_positive)
    return {mode:{role:one(mode,role) for role in ("androidJni","androidC","macC")}
            for mode in sc.MODES}


def metric_pair(ref,hyp,language):
    return {"CER":score(ref,hyp,"CER"),
            "WER":score(ref,hyp,"WER") if language=="en" else "NOT_APPLICABLE"}


def historical_report():
    refs,jni,direct,mac=historical_inputs()
    rows=[];aggregate={};cross_aggregate={}
    def accumulate(table,key,metric):
        acc=table.setdefault(key,Counter())
        acc.update({k:metric[k] for k in ("referenceTokens","hypothesisTokens","matches",
                    "substitutions","deletions","insertions","errors")})
        acc["cases"]+=1
        if metric["rate"] is not None:
            acc["macroRateSum"]+=metric["rate"]
            acc["macroCases"]+=1
    for (case,mode),jg in jni.items():
        dg,mg=direct[case,mode],mac[case,mode]
        units={role:sc.units(mode,g) for role,g in (("androidJni",jg),("androidC",dg),("macC",mg))}
        raw={role:raw_text(u) for role,u in units.items()}
        lang=LANG[case]
        human={role:metric_pair(refs[case],hyp,lang) for role,hyp in raw.items()} if lang else None
        cross=metric_pair(raw["macC"],raw["androidJni"],lang)
        condition=("synthetic-zero" if case=="silence" else "repeat-derived" if case=="en-repeat"
                   else "short-read-speech-noise-unmeasured")
        row=dict(case=case,language=lang,condition=condition,mode=mode,frames=sc.FRAMES[case],humanReference=refs[case],
                 rawText=raw,humanScores=human,macReferenceScores=cross,
                 humanTiming="NOT_MEASURED",sameDeviceFullV2="NOT_MEASURED",
                 sameDeviceAvailableNonNullExact=sc.nonnull(jg)==dg,
                 sameDeviceFinalExact=units["androidJni"]==units["androidC"],
                 historicalStrictMacFinalExact=units["androidJni"]==units["macC"],
                 crossHostAvailablePackets=available_packets(mg,jg),
                 crossHostFinalUnitAlignment=align_units(units["macC"],units["androidJni"]),
                 eventDiagnostics=event_diagnostics(mg,jg) if mode=="LIVE" else "NOT_APPLICABLE")
        if lang is None:
            row["silence"]={role:silence_observation(mode,g,units[role],raw[role])
                            for role,g in (("androidJni",jg),("androidC",dg),("macC",mg))}
        else:
            # Keep repeat as a separately reported stress case, never count
            # four repeats of one clip as independent language samples.
            if case!="en-repeat":
                for role,scores in human.items():
                    for metric,value in scores.items():
                        if value=="NOT_APPLICABLE":continue
                        key=(lang,condition,mode,role,metric)
                        accumulate(aggregate,key,value)
                for metric,value in cross.items():
                    if value=="NOT_APPLICABLE":continue
                    accumulate(cross_aggregate,(lang,condition,mode,"androidJni-vs-macC",metric),value)
        rows.append(row)
    def language_report(table):
        return [dict(language=lang,condition=condition,mode=mode,role=role,metric=metric,
                     **{k:v for k,v in c.items() if k!="macroRateSum"},
                     pooledRate=c["errors"]/c["referenceTokens"] if c["referenceTokens"] else None,
                     macroRate=c["macroRateSum"]/c["macroCases"] if c["macroCases"] else None)
                for (lang,condition,mode,role,metric),c in sorted(table.items())]
    return dict(schema=1,kind="HISTORICAL_DRAFT_DIAGNOSTICS_ONLY",
                acceptance="NOT_MEASURED_PENDING_APPROVED_THRESHOLDS_AND_REAL_TARGETS",
                sameDeviceFullV2="NOT_MEASURED",historicalStrictMacFinal="FAIL" if any(
                    not x["historicalStrictMacFinalExact"] for x in rows) else "PASS_AVAILABLE_FINAL_ONLY",
                attribution="CC BY-SA 4.0 transcription/text derivatives; results/NOTICE.md and tests/fixtures/NOTICE.md",
                corpusScope="3 short public speech clips, synthetic silence, repeat stress only; no independent holdout",
                unicodeDatabase=unicodedata.unidata_version,cases=rows,
                perLanguageConditionHuman=language_report(aggregate),
                perLanguageConditionCrossHost=language_report(cross_aggregate),
                silenceByModeAndRole=silence_aggregate(rows))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--output",type=Path,required=True,help="fresh local JSON report (licensed text; do not commit raw report)")
    a=p.parse_args()
    try:
        report=historical_report()
        data=json.dumps(report,ensure_ascii=False,sort_keys=True,allow_nan=False,indent=2)+"\n"
    except (ValueError,OSError,KeyError,TypeError,OverflowError,RecursionError) as e:
        p.exit(2,"INVALID/INCOMPLETE HISTORICAL EVIDENCE: "+str(e)+"\n")
    try:
        with a.output.open("x",encoding="utf-8") as f:f.write(data)
    except OSError as e:
        p.exit(2,"BLOCKED LOCAL REPORT OUTPUT: "+str(e)+"\n")
    print("HISTORICAL QUALITY DIAGNOSTICS ONLY; formal same-device V2 NOT_MEASURED; historical strict Mac final "+report["historicalStrictMacFinal"])
    print("No quality thresholds approved; #19 real target requirements unchanged.")


if __name__=="__main__":
    main()
