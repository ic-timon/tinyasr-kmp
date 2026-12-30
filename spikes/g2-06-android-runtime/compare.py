#!/usr/bin/env python3
"""Compare actual packaged JNI packets, same-device direct C and Mac C.

Reports strict observed differences; no timestamp rounding/tolerance change.
By default exit nonzero when cross-host unit comparison fails; --report-only
permits collecting evidence without changing the reported strict result.
"""
import argparse
import json
from pathlib import Path

FIXTURES=("en","zh","yue","silence","en-repeat")
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--raw",required=True,type=Path)
p.add_argument("--direct",required=True,type=Path)
p.add_argument("--mac",required=True,type=Path)
p.add_argument("--report-only",action="store_true")
args=p.parse_args()

def rows(path):
    return [json.loads(line) for line in path.read_text().splitlines() if line]
def c_packets(source,mode,round_index=2):
    kinds=("file_next","file_finish") if mode=="FILE" else ("session_push","session_finish")
    return [r["data"] for r in source if r.get("round")==round_index and r["kind"] in kinds]
def units(mode,packets):
    if mode=="FILE": return [unit for packet in packets for unit in packet]
    result=[]
    for packet in packets:
        for event in packet:
            if event["type"]=="commit": result.extend(event["words"])
            elif event["type"]=="replace": result=list(event["words"])
    return result
def normalized(unit):
    return unit["text"],unit["start"],unit["end"],unit.get("join",False)
def same_units(a,b):
    return [normalized(x) for x in a]==[normalized(x) for x in b]

raw=rows(args.raw)
cross_ok=True
same_ok=True
same_raw_ok=True
for fixture in FIXTURES:
    direct=rows(args.direct/f"direct-c-{fixture}.jsonl")
    mac=rows(args.mac/f"{fixture}.jsonl")
    for mode in ("FILE","LIVE"):
        android=[json.loads(row["raw"]) for row in raw if row["fixture"]==fixture and row["mode"]==mode and row["raw"] is not None]
        same=c_packets(direct,mode); other=c_packets(mac,mode)
        android_units=units(mode,android); same_c=units(mode,same); other_c=units(mode,other)
        same_final=same_units(android_units,same_c); cross_final=same_units(android_units,other_c)
        same_packets=android==same; cross_packets=android==other
        same_raw_ok &= same_packets
        repeat_exact=c_packets(direct,mode,0)==c_packets(direct,mode,1)
        same_ok &= same_final
        cross_ok &= cross_final
        print(json.dumps({"fixture":fixture,"mode":mode,"androidPackets":len(android),"directPackets":len(same),
                          "macPackets":len(other),"androidFinalUnits":len(android_units),
                          "directFinalUnits":len(same_c),"macFinalUnits":len(other_c),
                          "sameDeviceRawPacketsExact":same_packets,"sameDeviceFinalExact":same_final,
                          "directUnformattedRoundsExact":repeat_exact,
                          "macRawPacketsExact":cross_packets,"macFinalExact":cross_final},ensure_ascii=False))
        if not same_final:
            print("SAME DEVICE FINAL DIFFERENCE",fixture,mode)
        if not cross_final:
            for i in range(max(len(android_units),len(other_c))):
                left=android_units[i] if i<len(android_units) else None
                right=other_c[i] if i<len(other_c) else None
                if left is None or right is None or normalized(left)!=normalized(right):
                    print(json.dumps({"fixture":fixture,"mode":mode,"unitIndex":i,"android":left,"mac":right},ensure_ascii=False))
    android_lid=next(r for r in direct if r.get("round")==2 and r["kind"]=="lid")
    mac_lid=next(r for r in mac if r.get("round")==2 and r["kind"]=="lid")
    print(json.dumps({"fixture":fixture,"directAndroidLid":android_lid,"macLid":mac_lid},ensure_ascii=False))
print("SAME_DEVICE_RAW_PACKETS="+("PASS" if same_raw_ok else "FAIL"))
print("SAME_DEVICE_FINAL="+("PASS" if same_ok else "FAIL"))
print("STRICT_MAC_FINAL="+("PASS" if cross_ok else "FAIL"))
if not args.report_only and (not same_raw_ok or not same_ok or not cross_ok): raise SystemExit(1)
