#!/usr/bin/env python3
"""Strict offline runtime trace validator; never accesses a device.

Historical #67 data lack direct-C null/void calls and JNI frame lengths.
Report their actual available evidence separately; formal v2 requires
complete measured call records and declared/hashed provenance.
"""
import argparse
import hashlib
import json
import math
import re
from pathlib import Path
from validation_inputs import PINNED, verified_bytes

ROOT=Path(__file__).resolve().parent
FRAMES={"en":120640,"zh":89280,"yue":78720,"silence":32000,"en-repeat":578560}
MODES=("FILE","LIVE")
BLOCK=1600
INPUTS={k:v for k,v in PINNED.items() if not k.startswith("reference/")}
INPUTS["pcm/en-repeat.f32le"]="6db2815eb04ffd680b87ea335cb6b49e275f84ef118b05e8b8e18691411586ed"
MAX_BYTES=64*1024*1024
MAX_PACKET=4*1024*1024
MAX_DEPTH=64
MAX_EVENTS=1024
MAX_UNITS=65536
MAX_TEXT_CHARS=1024*1024
# Kotlin Duration reserves +/-MAX_MILLIS as infinity; finite wire
# seconds must remain below the millisecond sentinel after conversion.
MAX_DURATION_MILLIS=(1<<62)-1
HEX=re.compile(r"[0-9a-f]{64}\Z")

def require(ok,message):
    if not ok: raise ValueError(message)
def sha(data):return hashlib.sha256(data).hexdigest()
def canonical(value):
    return json.dumps(value,ensure_ascii=False,sort_keys=True,separators=(",",":"),allow_nan=False).encode()
def unique(pairs):
    result={}
    for k,v in pairs:
        require(k not in result,"duplicate JSON key");result[k]=v
    return result
def bounded_depth(text,limit):
    # Scan before json.loads, including ignored fields. Quoted strings and
    # escapes do not affect structural depth; the JSON reader checks grammar.
    depth=0;quoted=False;escaped=False
    for ch in text:
        if quoted:
            if escaped:escaped=False
            elif ch=="\\":escaped=True
            elif ch=='"':quoted=False
        elif ch=='"':quoted=True
        elif ch in "[{":
            depth+=1;require(depth<=limit,"JSON nesting exceeds limit")
        elif ch in "]}":
            depth-=1;require(depth>=0,"invalid JSON nesting")
def strict_json(text,*,depth=MAX_DEPTH+1):
    bounded_depth(text,depth)
    def reject(_):raise ValueError("non-finite JSON")
    def number(value):
        result=float(value);require(math.isfinite(result),"non-finite JSON number");return result
    return json.loads(text,object_pairs_hook=unique,parse_constant=reject,parse_float=number)
def read_file(path):
    require(path.is_file() and not path.is_symlink(),"invalid trace/manifest file")
    require(0<path.stat().st_size<=MAX_BYTES,"invalid trace/manifest size")
    return path.read_bytes()
def read_trace(path):
    marker=path.with_name(path.name+".retrieval-error")
    require(not marker.exists() and not marker.is_symlink(),"trace retrieval failed")
    return read_file(path)
def read_rows(data):
    text=data.decode("utf-8","strict")
    require(text.endswith("\n"),"unterminated JSONL")
    lines=text.split("\n")[:-1]
    require(all(lines),"empty JSONL row")
    return [strict_json(line) for line in lines]
def integer(value):return type(value) is int
def exact_keys(row,keys):
    require(type(row)is dict and set(row)==set(keys),"invalid row schema")
def finite_number(value):return type(value) in (int,float) and math.isfinite(value)
def finite_time(value):
    return finite_number(value) and 0<=value and float(value)*1000<MAX_DURATION_MILLIS
def utf16_chars(value):
    # Kotlin String.length counts UTF-16 code units, not Unicode scalars.
    return len(value.encode("utf-16-le","surrogatepass"))//2
def validate_unit(unit):
    require(type(unit)is dict and {"text","start","end"}<=set(unit),"invalid timed unit")
    require(type(unit["text"])is str,"invalid unit text")
    require(finite_time(unit["start"]) and finite_time(unit["end"]) and
            unit["start"]<=unit["end"],"invalid unit time")
    require("join" not in unit or type(unit["join"])is bool,"invalid join flag")
def packet(mode,raw):
    if raw is None:return None
    require(type(raw)is str and 0<len(raw.encode())<=MAX_PACKET,"invalid raw packet")
    require(utf16_chars(raw)<=MAX_PACKET,"event JSON exceeds char limit")
    data=strict_json(raw,depth=MAX_DEPTH)
    require(type(data)is list,"packet must be JSON array")
    units_count=0;text_chars=0
    def parse_units(value):
        nonlocal units_count,text_chars
        require(type(value)is list,"expected timed unit array")
        units_count+=len(value)
        require(units_count<=MAX_UNITS,"too many timed units")
        for unit in value:
            validate_unit(unit)
            text_chars+=utf16_chars(unit["text"])
            require(text_chars<=MAX_TEXT_CHARS,"timed text exceeds limit")
    if mode=="FILE":
        parse_units(data)
    else:
        require(len(data)<=MAX_EVENTS,"too many events")
        for event in data:
            require(type(event)is dict and event.get("type") in ("commit","replace","partial","eou"),"invalid LIVE event")
            kind=event["type"]
            if kind in ("commit","replace"):
                parse_units(event.get("words"))
            elif kind=="partial":
                parse_units(event.get("open"))
                parse_units(event.get("tail"))
            else:
                require(finite_time(event.get("at")),"invalid EOU time")
                probability=event.get("p")
                require(finite_number(probability) and 0<=probability<=1,"invalid EOU probability")
    return data
def units(mode,rows):
    result=[]
    for row in rows:
        data=packet(mode,row["raw"])
        if data is None:continue
        if mode=="FILE":result.extend(data)
        else:
            for e in data:
                if e["type"]=="commit":result.extend(e["words"])
                elif e["type"]=="replace":result=list(e["words"])
    return [(u["text"],u["start"],u["end"],u.get("join",False)) for u in result]
def validate_trace(rows,*,legacy=False,frames=FRAMES):
    """Strictly consume global fixture/mode order and every call.

    For historical JNI rows only, infer expected frame boundaries from
    schedule and fixture length; never present inferred metadata as measured.
    """
    index=0;groups={}
    for fixture,total in frames.items():
        for mode in MODES:
            group=[];call=0;offset=0
            def take(kind,phase,start,count):
                nonlocal index,call
                require(index<len(rows),"missing call")
                r=rows[index];index+=1
                keys=("fixture","mode","kind","call","raw")
                if not legacy:keys+=("schema","phase","frameStart","frameCount","frameEnd")
                exact_keys(r,keys)
                require(r["fixture"]==fixture and r["mode"]==mode and r["kind"]==kind and
                        integer(r["call"]) and r["call"]==call,
                        "missing, extra or reordered call/group")
                if not legacy:
                    require(integer(r["schema"]) and r["schema"]==2 and r["phase"]==phase and
                            all(integer(r[k]) for k in ("frameStart","frameCount","frameEnd")) and
                            (r["frameStart"],r["frameCount"],r["frameEnd"])==(start,count,start+count),
                            "phase/frame mismatch")
                raw=r["raw"];data=packet(mode,raw)
                if mode=="FILE" and kind in ("push","finish"):
                    require(raw is None,"FILE void call returned packet")
                if mode=="LIVE":require(raw is not None,"LIVE call returned null")
                group.append(dict(fixture=fixture,mode=mode,kind=kind,call=call,phase=phase,
                                  frameStart=start,frameCount=count,frameEnd=start+count,raw=raw))
                call+=1
                return raw
            def drain(phase):
                for _ in range(4096):
                    if take("next",phase,offset,0) is None:return
                raise ValueError("missing terminal null or oversized drain")
            while offset<total:
                count=min(BLOCK,total-offset)
                take("push","input",offset,count);offset+=count
                if mode=="FILE":drain("input")
            take("finish","finish",offset,0)
            if mode=="FILE":drain("finish")
            groups[fixture,mode]=group
    require(index==len(rows),"extra call/group")
    return groups
def receipt(group):
    calls=[{k:v for k,v in row.items() if k!="raw"}|{
        "rawSha256":None if row["raw"] is None else sha(row["raw"].encode())} for row in group]
    final=units(group[0]["mode"],group)
    return {"calls":calls,"scheduleRawSha256":sha(canonical(calls)),
            "finalUnits":final,"finalUnitsSha256":sha(canonical(final))}
def final_differences(left,right):
    result=[]
    for index in range(max(len(left),len(right))):
        a=left[index] if index<len(left) else None
        b=right[index] if index<len(right) else None
        if a==b:continue
        if a is None or b is None:kinds=["unit_count"]
        else:
            kinds=[]
            if a[0]!=b[0]:kinds.append("text")
            if a[1:3]!=b[1:3]:kinds.append("timing")
            if a[3]!=b[3]:kinds.append("join")
        result.append({"index":index,"kinds":kinds})
    return result
def legacy_c(data,fixture,mode,round_index=2):
    """Extract exact embedded C raw bytes and validate measured frame/phase.
    Old C reference deliberately omitted void/null FILE calls."""
    out=[];total=FRAMES[fixture];offset=0;finished=False;previous=0
    kinds=("file_next","file_finish") if mode=="FILE" else ("session_push","session_finish")
    for line in data.decode("utf-8").splitlines():
        row=strict_json(line)
        if row.get("round")!=round_index or row.get("kind") not in kinds:continue
        exact_keys(row,("kind","round","frame","data"))
        frame=row["frame"];kind=row["kind"]
        require(integer(frame) and 0<frame<=total,"legacy C frame invalid")
        prefix=f'{{"kind":"{kind}","round":{round_index},"frame":{frame},"data":'
        require(line.startswith(prefix) and line.endswith("}"),"legacy C raw envelope mismatch")
        raw=line[len(prefix):-1]
        packet(mode,raw)
        require(strict_json(raw)==row["data"],"legacy C embedded raw mismatch")
        if mode=="LIVE":
            if kind=="session_push":
                require(not finished and frame==min(offset+BLOCK,total) and offset<total,"legacy C LIVE push frame mismatch")
                offset=frame;phase="input"
            else:
                require(not finished and offset==total and frame==total,"legacy C LIVE finish mismatch")
                finished=True;phase="finish"
        else:
            if kind=="file_next":
                require(not finished and frame>=previous and (frame%BLOCK==0 or frame==total),"legacy C next phase/frame mismatch")
                phase="input"
            else:
                require(frame==total,"legacy C finish frame mismatch")
                finished=True;phase="finish"
            previous=frame
        out.append(dict(mode=mode,phase=phase,frameEnd=frame,
                        kind=("next" if mode=="FILE" else "push" if phase=="input" else "finish"),raw=raw))
    if mode=="LIVE":require(finished and offset==total,"legacy C LIVE missing finish/push")
    return out
def nonnull(group):
    return [{k:r[k] for k in ("mode","phase","frameEnd","kind","raw")} for r in group if r["raw"] is not None]
def historical(receipts):
    direct_dir=ROOT/"results";mac_dir=ROOT.parent/"g1-01/results"
    sums={}
    for digest,name in (line.split() for line in (direct_dir/"SHA256SUMS").read_text().splitlines()):
        require(name not in sums,"duplicate historical checksum entry")
        sums[name]=digest
    require({"raw-events.jsonl",*(f"direct-c-{f}.jsonl" for f in FRAMES)}<=set(sums),"historical checksum coverage missing")
    # Check committed evidence byte hashes before interpreting it.
    for name,digest in sums.items():
        require(Path(name).name==name and HEX.fullmatch(digest),"bad historical checksum entry")
        verified_bytes(direct_dir/name,digest)
    raw=verified_bytes(direct_dir/"raw-events.jsonl",sums["raw-events.jsonl"])
    groups=validate_trace(read_rows(raw),legacy=True)
    same=True;cross=True
    for (fixture,mode),group in groups.items():
        direct=verified_bytes(direct_dir/f"direct-c-{fixture}.jsonl",sums[f"direct-c-{fixture}.jsonl"])
        mac=verified_bytes(mac_dir/f"{fixture}.jsonl",PINNED[f"reference/{fixture}.jsonl"])
        a=legacy_c(direct,fixture,mode);b=legacy_c(mac,fixture,mode)
        equal=nonnull(group)==a
        final=units(mode,group)==units(mode,a)
        cross_final=units(mode,group)==units(mode,b)
        same &= equal and final;cross &= cross_final
        print(json.dumps(dict(fixture=fixture,mode=mode,jniCalls=len(group),
            sameDeviceMeasuredNonNullPacketsExact=equal,sameDeviceFinalExact=final,
            crossHostFinalExact=cross_final,fullDirectScheduleMeasured=(mode=="LIVE"),
            crossHostFinalDifferences=final_differences(units(mode,group),units(mode,b)))))
        receipts[f"{fixture}/{mode}"]={"jniInferredFrameSchedule":receipt(group),
            "directMeasuredNonNull":[dict(phase=r["phase"],frameEnd=r["frameEnd"],rawSha256=sha(r["raw"].encode())) for r in a]}
    print("HISTORICAL_SAME_DEVICE_AVAILABLE="+("PASS" if same else "FAIL"))
    print("HISTORICAL_FULL_DIRECT_FILE_SCHEDULE=NOT_MEASURED")
    print("STRICT_MAC_FINAL="+("PASS" if cross else "FAIL"))
    print("FORMAL_ACCEPTANCE=INCOMPLETE_HISTORICAL")
    return 2
def bundle(trace,manifest,artifact,role):
    data=read_trace(trace);m=strict_json(read_file(manifest).decode())
    exact_keys(m,("schema","role","runId","deviceId","arch","pageSize","abi","kind","inputs","artifactSha256","traceSha256"))
    require(integer(m["schema"]) and m["schema"]==2 and m["role"]==role,"manifest role/schema mismatch")
    for key in ("runId","deviceId","arch"):
        require(type(m[key])is str and 0<len(m[key])<=128,"manifest identity invalid")
    require(integer(m["pageSize"]) and m["pageSize"] in (4096,16384,65536) and integer(m["abi"]) and m["abi"]==10,"manifest page/ABI")
    require(m["kind"] in ("observed","synthetic"),"manifest evidence kind invalid")
    if m["kind"]=="observed":
        require(m["arch"] in (("arm64",) if role=="mac" else ("arm64-v8a","x86_64")),"observed role architecture invalid")
    require(m["inputs"]==INPUTS,"manifest fixture/model pins mismatch")
    require(type(m["traceSha256"])is str and m["traceSha256"]==sha(data),"trace digest mismatch")
    require(type(m["artifactSha256"])is str and HEX.fullmatch(m["artifactSha256"]),"artifact digest invalid")
    verified_bytes(artifact,m["artifactSha256"])
    return m,validate_trace(read_rows(data))
def json_equal(a,b):
    # JSON booleans are not numbers despite Python bool subclassing int.
    if type(a) in (int,float) and type(b) in (int,float):return a==b
    if type(a) is not type(b):return False
    if isinstance(a,list):return len(a)==len(b) and all(json_equal(x,y) for x,y in zip(a,b))
    if isinstance(a,dict):return a.keys()==b.keys() and all(json_equal(a[k],b[k]) for k in a)
    return a==b
def formal(args,receipts):
    jm,j=bundle(*args.jni,"jni")
    dm,d=bundle(*args.direct,"direct")
    mm,m=bundle(*args.mac,"mac")
    require(all(jm[k]==dm[k] for k in ("deviceId","arch","pageSize","abi","kind")),"declared same-device provenance mismatch")
    require(mm["kind"]==jm["kind"] and mm["deviceId"]!=jm["deviceId"],"declared cross-host provenance mismatch")
    same=True;cross=True
    for key,jg in j.items():
        dg=d[key];mg=m[key];mode=key[1]
        def schedule(g):return [{k:v for k,v in row.items() if k!="raw"} for row in g]
        schedule_equal=schedule(jg)==schedule(dg)
        parsed_equal=schedule_equal and all(json_equal(packet(mode,a["raw"]),packet(mode,b["raw"])) for a,b in zip(jg,dg))
        final=units(mode,jg)==units(mode,dg);cross_final=units(mode,jg)==units(mode,mg)
        same &= schedule_equal and parsed_equal and final;cross &= cross_final
        print(json.dumps(dict(fixture=key[0],mode=mode,sameDeviceFullScheduleExact=schedule_equal,
                         sameDeviceParsedPacketsExact=parsed_equal,sameDeviceRawBytesExact=jg==dg,
                         sameDeviceFinalExact=final,macFullScheduleRawExact=jg==mg,macFinalExact=cross_final,
                         sameDeviceFinalDifferences=final_differences(units(mode,jg),units(mode,dg)),
                         macFinalDifferences=final_differences(units(mode,jg),units(mode,mg)))))
        receipts["/".join(key)]={"jni":receipt(jg),"direct":receipt(dg),"mac":receipt(mg)}
    print("DECLARED_PROVENANCE_KIND="+jm["kind"])
    print("SAME_DEVICE_FULL_SCHEDULE_PARSED="+("PASS" if same else "FAIL"))
    print("STRICT_MAC_FINAL="+("PASS" if cross else "FAIL"))
    print("FORMAL_COMPARISON="+("PASS" if same and cross else "FAIL"))
    print("RUNTIME_ACCEPTANCE="+("NOT_ACTUAL_SYNTHETIC" if jm["kind"]=="synthetic" else "REQUIRES_INDEPENDENT_OBSERVED_PROVENANCE_AND_TARGET_GATES"))
    return 0 if same and cross else 1
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--historical",action="store_true")
    for role in ("jni","direct","mac"):p.add_argument("--"+role,nargs=3,type=Path,metavar=("TRACE","MANIFEST","ARTIFACT"))
    p.add_argument("--receipt",type=Path)
    a=p.parse_args();receipts={}
    try:
        if a.historical:
            require(not any((a.jni,a.direct,a.mac)),"historical vs formal mutually exclusive")
            code=historical(receipts)
        else:
            require(all((a.jni,a.direct,a.mac)),"three formal trace/manifest/artifact triples required")
            code=formal(a,receipts)
        if a.receipt:
            with a.receipt.open("x",encoding="utf-8") as f:json.dump(receipts,f,ensure_ascii=False,sort_keys=True,indent=2);f.write("\n")
        return code
    except (ValueError,TypeError,KeyError,OverflowError,OSError,RecursionError) as e:
        print("INVALID_EVIDENCE:",e);return 2
if __name__=="__main__":raise SystemExit(main())
