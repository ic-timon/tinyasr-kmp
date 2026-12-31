#!/usr/bin/env python3
"""Metadata-only draft corpus planning and validation; no acquisition/runtime.

The CLI reads only three explicitly supplied, already pinned FLEURS dev
TSVs and their existing metadata card/API. Output is hashes/locators of
unreviewed calibration candidates, never an observed or approved manifest.
"""
import argparse
import hashlib
import json
import re
from collections import Counter
from pathlib import Path

import quality_diagnostics as quality
import strict_compare as sc
from validation_inputs import verified_bytes

ROOT=Path(__file__).resolve().parent
REPO=ROOT.parent.parent
API_SHA="4240190d58add564acef834d0d31ad216ede6bf590dd2ef5a71f6d7fb0245121"
FLEURS_REV="70bb2e84b976b7e960aa89f1c648e09c59f894dd"
LANGS={"en_us":"en","cmn_hans_cn":"zh-Hans","yue_hant_hk":"yue"}
BINS=("short","medium","long")
SEED="tinyasr-kmp-g2-06-prereg-calibration-v1"
LICENSES={"CC0-1.0","CC-BY-4.0","CC-BY-SA-4.0","Apache-2.0"}
CONDITIONS={"unmeasured","clean","noisy","no-speech"}
MAX_ROWS=4096


def require(ok,why):
    if not ok: raise ValueError(why)


def digest(value):
    return sc.sha(sc.canonical(value))


def hexsha(v):
    return type(v) is str and sc.HEX.fullmatch(v) is not None


def tagged(v):
    return type(v) is str and re.fullmatch(r"[A-Za-z0-9_.-]{1,80}",v) is not None


def immutable_revision(value):
    return type(value) is str and re.fullmatch(r"[0-9a-f]{40}|[0-9a-f]{64}",value) is not None


def raw_sha(text):
    require(type(text) is str,"invalid reference text")
    return sc.sha(text.encode("utf-8"))


def score_ref_sha(text,language):
    return digest(quality.tokens(text,"WER" if language=="en" else "CER"))


def duration_bin(n):
    return "short" if n<80000 else "medium" if n<240000 else "long" if n<960000 else "stress"


def parse_tsv(data):
    """No source text or contributor metadata in output, only digests."""
    rows=[];seen=set()
    for i,line in enumerate(data.splitlines(keepends=True),1):
        fields=line.decode("utf-8","strict").removesuffix("\n").removesuffix("\r").split("\t")
        require(len(fields)==7 and fields[0].isdigit() and fields[5].isdigit(),"invalid FLEURS TSV row")
        ident,name,raw,source_norm,_,frames,_=fields
        frames=int(frames)
        require(re.fullmatch(r"[0-9]{1,40}\.wav",name) is not None and name not in seen
                and raw.strip() and source_norm.strip() and 0<frames<=9600000,"unsafe/duplicate/empty FLEURS item")
        seen.add(name)
        rows.append(dict(row=i,rowSha256=sc.sha(line),sourceSentenceKey=digest(["FLEURS",FLEURS_REV,ident]),
                         sentenceId=int(ident),member="dev/"+name,frames=frames,
                         rawReferenceSha256=raw_sha(raw),sourceNormalizedSha256=raw_sha(source_norm),
                         raw=raw)) # raw retained only in memory for duplicate/scoring hash
        require(len(rows)<=MAX_ROWS,"too many candidate rows")
    require(rows,"empty FLEURS TSV")
    return rows


def candidate_selection(rows_by_locale,excluded_sentences,per_bin=4):
    require(type(per_bin) is int and 0<per_bin<=20 and set(rows_by_locale)==set(LANGS),
            "invalid selection plan")
    used=set(excluded_sentences);raw_seen=set();score_seen=set();selected=[]
    for locale,lang in LANGS.items():
        ordered=sorted(rows_by_locale[locale],
                       key=lambda r:digest([SEED,locale,r["rowSha256"]]))
        for bucket in BINS:
            candidates=[]
            for r in ordered:
                score_sha=score_ref_sha(r["raw"],lang)
                text_hashes={r["rawReferenceSha256"],r["sourceNormalizedSha256"]}
                if (duration_bin(r["frames"])!=bucket or r["sentenceId"] in used
                        or bool(text_hashes & raw_seen) or score_sha in score_seen
                        or not quality.tokens(r["raw"],"WER" if lang=="en" else "CER")):
                    continue
                candidates.append({k:v for k,v in r.items() if k!="raw"}|{
                    "language":lang,"sourceLocale":locale,"durationBin":bucket,
                    "scoringReferenceSha256":score_sha,
                    "speakerKey":None,"sessionKey":None,"audioSha256":None,"pcmSha256":None,
                    "condition":"unmeasured","humanTiming":"NOT_MEASURED",
                    "partition":"calibration-candidate","rights":"PENDING_ITEM_REVIEW",
                    "referenceStatus":"SOURCE_SCRIPT_NOT_AUDIO_VERIFIED"})
                used.add(r["sentenceId"]);raw_seen.update(text_hashes);score_seen.add(score_sha)
                if len(candidates)==per_bin:break
            require(len(candidates)==per_bin,"insufficient distinct candidates in "+locale+"/"+bucket)
            selected.extend(candidates)
    return selected


def metadata_plan(api_path,card_path,tsv_dir):
    fixture=sc.strict_json(verified_bytes(REPO/"tests/fixtures/manifest.json",quality.FIXTURE_MANIFEST).decode())
    api=sc.strict_json(verified_bytes(api_path,API_SHA).decode())
    card=fixture["fleurs"]["model_card"]
    card_bytes=verified_bytes(card_path,card["sha256"])
    require(len(card_bytes)==card["size"] and api["sha"]==FLEURS_REV==fixture["fleurs"]["revision"]
            and api["cardData"]["license"]==["cc-by-4.0"] and api["private"] is False
            and api["gated"] is False,"unexpected source revision/metadata rights")
    catalog={x["rfilename"]:x for x in api["siblings"]}
    require(len(catalog)==len(api["siblings"]),"duplicate source catalog")
    by_locale={x["source"]["locale"]:x for x in fixture["speech"]};rows_by_locale={};info={}
    for locale,lang in LANGS.items():
        source=by_locale[locale]["source"]; tsv=source["tsv_file"]
        data=verified_bytes(tsv_dir/(locale+".tsv"),tsv["sha256"])
        require(len(data)==tsv["size"] and hashlib.sha1(b"blob "+str(len(data)).encode()+b"\0"+data).hexdigest()
                ==tsv["git_blob"]==catalog[source["tsv_path"]]["blobId"],"source TSV git blob mismatch")
        rows=parse_tsv(data);rows_by_locale[locale]=rows
        cfg=next(x for x in api["cardData"]["dataset_info"] if x["config_name"]==locale)
        split={x["name"]:x for x in cfg["splits"]}
        require(split["validation"]["num_examples"]==len(rows) and
                not ({"speaker_id","session_id"} & {x["name"] for x in cfg["features"]}),
                "speaker/schema or source count changed; review")
        archives={}
        for role in ("dev","test"):
            path=f"data/{locale}/audio/{role}.tar.gz";item=catalog[path]
            require(hexsha(item["lfs"]["sha256"]) and item["lfs"]["size"]==item["size"],"invalid archive metadata")
            archives[role]=dict(path=path,compressedBytes=item["size"],sha256=item["lfs"]["sha256"],
                                 metadataOnly=True)
        require(archives["dev"]["sha256"]==source["archive_hf_lfs"]["sha256"],"dev archive metadata mismatch")
        c=Counter(duration_bin(r["frames"]) for r in rows)
        info[locale]=dict(language=lang,devRows=len(rows),devDistinctSentences=len({r["sentenceId"] for r in rows}),
                          devDurationRows={b:c[b] for b in (*BINS,"stress")},
                          estimatedDevPcmBytes=4*sum(r["frames"] for r in rows),
                          officialTestRows=split["test"]["num_examples"],archives=archives,
                          tsvSha256=tsv["sha256"],speakerSessions="NOT_PROVIDED",
                          acousticCondition="NOT_MEASURED",timing="NOT_PROVIDED")
    selected=candidate_selection(rows_by_locale,{x["source"]["sentence_id"] for x in fixture["speech"]})
    return dict(schema=1,kind="METADATA_CANDIDATES_ONLY",sourceRevision=FLEURS_REV,
                sourceApiSha256=API_SHA,sourceCardSha256=card["sha256"],selection=SEED,
                scope="No download/rights approval/observed audio/holdout or acceptance",
                corpus=info,selected=selected,selectedCount=len(selected),
                estimatedSelectedPcmBytes=sum(x["frames"] for x in selected)*4,
                maximumDevCompressedBytes=sum(x["archives"]["dev"]["compressedBytes"] for x in info.values()),
                untouchedTestCompressedBytes=sum(x["archives"]["test"]["compressedBytes"] for x in info.values()))


# Prospective versioned local manifest. This validates only structure and
# declared relationships, never independent rights, speakers or true run.
# Fields intentionally contain hashes, not names, raw transcript/audio,
# device identifiers or account/demographic/biometric metadata.
ROW_KEYS={"itemKey","source","sourceRevision","sourceSplit","partition","language","frames",
          "sourceItemSha256","sourceGroupKey","parallelTextKey","speakerKey","sessionKey",
          "audioSha256","pcmSha256","audioLicense","textLicense","rightsEvidenceSha256",
          "contentReviewSha256","referenceKind","rawReferenceSha256","sourceNormalizedSha256",
          "scoringReferenceSha256","referenceEvidenceSha256","condition","conditionEvidenceSha256",
          "timingKind","timingEvidenceSha256"}
SOURCE_KEYS={"id","revision","metadataSha256","licenseEvidenceSha256","identityDomain"}
HASH_KEYS={"sourceItemSha256","sourceGroupKey","parallelTextKey","speakerKey","sessionKey",
           "audioSha256","pcmSha256","rightsEvidenceSha256","contentReviewSha256",
           "rawReferenceSha256","sourceNormalizedSha256","scoringReferenceSha256",
           "referenceEvidenceSha256","conditionEvidenceSha256","timingEvidenceSha256"}


def validate_manifest(manifest):
    sc.exact_keys(manifest,("schema","kind","version","sources","items"))
    require(type(manifest["schema"]) is int and manifest["schema"]==1 and
            manifest["kind"]=="DECLARED_PREREG_DRAFT_ONLY" and tagged(manifest["version"]),
            "invalid draft manifest")
    sources={};canonical_metadata=set()
    require(type(manifest["sources"]) is list and 0<len(manifest["sources"])<=32,"invalid sources")
    for source in manifest["sources"]:
        sc.exact_keys(source,SOURCE_KEYS)
        require(tagged(source["id"]) and source["id"] not in sources and immutable_revision(source["revision"]) and
                tagged(source["identityDomain"]) and hexsha(source["metadataSha256"]) and
                hexsha(source["licenseEvidenceSha256"]),"source revision/rights identity missing")
        # One canonical metadata identity must have one source/rights/domain
        # declaration, even when relabeled under another public source ID.
        require(source["metadataSha256"] not in canonical_metadata,
                "duplicate canonical metadata source declaration")
        canonical_metadata.add(source["metadataSha256"])
        sources[source["id"]]=source
    seen={k:set() for k in ("itemKey","sourceItemSha256","audioSha256","pcmSha256")}
    # Group/identity/text isolation requires stable keys across entire
    # project, not per split. Hashes are declarations (no identity recovery).
    split_keys={};speech_text_keys=set()
    items={}
    require(type(manifest["items"]) is list and 0<len(manifest["items"])<=MAX_ROWS,"invalid items")
    for row in manifest["items"]:
        sc.exact_keys(row,ROW_KEYS)
        src=sources.get(row["source"]) if type(row["source"]) is str else None
        require(src is not None and hexsha(row["itemKey"]) and row["sourceRevision"]==src["revision"]
                and row["sourceSplit"] in ("dev","test","train","other")
                and row["partition"] in ("calibration","holdout") and row["language"] in (*LANGS.values(),None)
                and type(row["frames"]) is int and 0<row["frames"]<=9600000
                and type(row["condition"]) is str and row["condition"] in CONDITIONS,"invalid item source/scope")
        require((row["partition"]=="holdout")==(row["sourceSplit"]=="test"),
                "test is reserved for untouched declared holdout, never calibration")
        require(all(row[k] is None or hexsha(row[k]) for k in HASH_KEYS)
                and hexsha(row["sourceItemSha256"]),"invalid hash identity")
        require(row["audioLicense"] in (None,*LICENSES) and row["textLicense"] in (None,*LICENSES),
                "unsupported/restrictive item license")
        require((row["condition"]=="unmeasured")== (row["conditionEvidenceSha256"] is None),
                "condition lacks explicit evidence or is falsely labeled")
        require(row["referenceKind"] in ("missing","source-script","human-reviewed","synthetic-empty")
                and row["timingKind"] in ("missing","human-word","human-utterance"),"invalid reference/annotation kind")
        if row["referenceKind"]=="missing":
            require(all(row[k] is None for k in ("rawReferenceSha256","sourceNormalizedSha256",
                        "scoringReferenceSha256","referenceEvidenceSha256")),"missing ref with false provenance")
        else:
            require(all(hexsha(row[k]) for k in ("rawReferenceSha256","sourceNormalizedSha256","scoringReferenceSha256",
                        "referenceEvidenceSha256")),"reference hash/evidence missing")
        if row["language"] is not None and row["referenceKind"]!="missing":
            require(row["rawReferenceSha256"]!=raw_sha("") and row["sourceNormalizedSha256"]!=raw_sha("")
                    and row["scoringReferenceSha256"]!=score_ref_sha("",row["language"]),
                    "speech reference cannot be empty or normalize to empty")
        require((row["timingKind"]=="missing")== (row["timingEvidenceSha256"] is None),
                "missing timing evidence")
        require(row["language"] is not None or row["referenceKind"] in ("missing","synthetic-empty"),
                "no-speech reference cannot be treated as speech")
        require(row["referenceKind"]!="synthetic-empty" or (row["language"] is None and
                row["rawReferenceSha256"]==raw_sha("") and row["sourceNormalizedSha256"]==raw_sha("")
                and row["scoringReferenceSha256"]==score_ref_sha("",None)),
                "empty synthetic reference must be no-speech and truly empty")
        require(row["condition"]!="no-speech" or row["language"] is None,"wrong no-speech label")
        require(row["language"] is not None or row["condition"] in ("unmeasured","no-speech"),"wrong no-speech condition")
        for k in seen:
            value=row[k]
            if value is not None:
                require(value not in seen[k],"duplicate item/content hash: "+k)
                seen[k].add(value)
        row_text_keys=set()
        for k in ("sourceGroupKey","parallelTextKey","speakerKey","sessionKey","rawReferenceSha256",
                  "sourceNormalizedSha256","scoringReferenceSha256"):
            value=row[k]
            if value is None or (row["language"] is None and k in
                ("rawReferenceSha256","sourceNormalizedSha256","scoringReferenceSha256")):continue
            # The raw/source-normalized fields are the SAME UTF-8 hash
            # domain: an identical digest in different rows must not be
            # disguised by swapping field names. Same row may contain both.
            key_kind="referenceUtf8Sha256" if k in ("rawReferenceSha256","sourceNormalizedSha256") else k
            if row["language"] is not None and k in ("parallelTextKey","rawReferenceSha256",
                                                       "sourceNormalizedSha256","scoringReferenceSha256"):
                row_text_keys.add((key_kind,value))
            # Same defined identity namespace through calibration/holdout;
            # content and parallel group hashes checked globally.
            domain=src["identityDomain"] if k in ("speakerKey","sessionKey","sourceGroupKey") else "global"
            key=(key_kind,domain,value)
            require(split_keys.get(key,row["partition"])==row["partition"],"calibration/holdout overlap: "+k)
            split_keys[key]=row["partition"]
        require(not (row_text_keys & speech_text_keys),"duplicate speech text/group across items")
        speech_text_keys.update(row_text_keys)
        items[row["itemKey"]]=row
    if any(r["partition"]=="holdout" for r in items.values()):
        require(any(r["partition"]=="calibration" for r in items.values()),
                "holdout requires declared calibration partition for isolation")
        # Unknown identity in either partition cannot demonstrate isolation.
        # Distinct namespaces may hide the same participants: conservatively
        # require a single audited namespace for a proposed split here.
        require(len({sources[r["source"]]["identityDomain"] for r in items.values()})==1,
                "cross-source identity overlap unverified")
        for r in items.values():
            common=("sourceGroupKey","audioSha256","pcmSha256","rightsEvidenceSha256","contentReviewSha256",
                    "conditionEvidenceSha256")
            require(all(hexsha(r[k]) for k in common) and r["audioLicense"] in LICENSES
                    and r["condition"]!="unmeasured","split provenance incomplete")
            if r["language"] is not None:
                require(all(hexsha(r[k]) for k in ("speakerKey","sessionKey","parallelTextKey",
                            "rawReferenceSha256","scoringReferenceSha256","referenceEvidenceSha256"))
                        and r["textLicense"] in LICENSES and r["referenceKind"]=="human-reviewed",
                        "speaker/session/reference split isolation incomplete")
    return items


def draft_text_score(manifest,item_key,reference,source_normalized,hypothesis):
    """Local calibration text diagnostics only; not evidence admission."""
    row=validate_manifest(manifest).get(item_key)
    require(row and row["partition"]=="calibration" and row["language"] is not None
            and row["referenceKind"]=="human-reviewed" and row["audioLicense"] in LICENSES
            and row["textLicense"] in LICENSES and all(hexsha(row[k]) for k in
                ("rightsEvidenceSha256","contentReviewSha256","audioSha256","pcmSha256")),
            "calibration text provenance incomplete")
    require(raw_sha(reference)==row["rawReferenceSha256"] and
            raw_sha(source_normalized)==row["sourceNormalizedSha256"] and
            score_ref_sha(reference,row["language"])==row["scoringReferenceSha256"],
            "reference/scoring hash mismatch")
    scores=quality.metric_pair(reference,hypothesis,row["language"])
    primary=scores["WER" if row["language"]=="en" else "CER"]
    require(primary["referenceTokens"]>0,"empty speech primary denominator")
    return dict(kind="DECLARED_CALIBRATION_TEXT_DIAGNOSTIC_ONLY",itemKey=item_key,
                score=scores,
                timing="NOT_MEASURED",acceptance="NOT_EVALUATED")


def declared_summary(rows,sources):
    domains={s["id"]:s["identityDomain"] for s in sources}
    groups={}
    for row in rows.values():
        key=(row["partition"],row["language"] or "no-speech")
        groups.setdefault(key,[]).append(row)
    return [dict(partition=partition,language=language,items=len(group),frames=sum(r["frames"] for r in group),
                 distinctDeclaredSpeakerKeys=len({(domains[r["source"]],r["speakerKey"]) for r in group if r["speakerKey"] is not None}),
                 missingSpeakerItems=sum(r["speakerKey"] is None for r in group),
                 distinctDeclaredSessionKeys=len({(domains[r["source"]],r["sessionKey"]) for r in group if r["sessionKey"] is not None}),
                 missingSessionItems=sum(r["sessionKey"] is None for r in group),
                 conditions=dict(Counter(r["condition"] for r in group)))
            for (partition,language),group in sorted(groups.items())]


def main():
    p=argparse.ArgumentParser(description=__doc__)
    mode=p.add_mutually_exclusive_group(required=True)
    mode.add_argument("--api",type=Path);mode.add_argument("--validate-draft",type=Path)
    p.add_argument("--card",type=Path);p.add_argument("--tsv-dir",type=Path);p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    try:
        if a.validate_draft:
            require(a.card is None and a.tsv_dir is None,"mixed input modes")
            data=sc.read_file(a.validate_draft)
            manifest=sc.strict_json(data.decode("utf-8","strict"))
            rows=validate_manifest(manifest)
            plan=dict(schema=1,kind="DECLARED_DRAFT_STRUCTURE_ONLY",manifestSha256=sc.sha(data),
                      partitionCounts=dict(Counter(r["partition"] for r in rows.values())),
                      declaredSummary=declared_summary(rows,manifest["sources"]),
                      missingMetadata={k:sum(r[k] is None for r in rows.values()) for k in
                         ("speakerKey","sessionKey","audioSha256","pcmSha256","rightsEvidenceSha256",
                          "contentReviewSha256","referenceEvidenceSha256","conditionEvidenceSha256",
                          "timingEvidenceSha256")},
                      independentEvidence="NOT_VERIFIED",acceptance="NOT_EVALUATED")
            message="DECLARED DRAFT STRUCTURE ONLY; no actual verified provenance or acceptance"
        else:
            require(a.card is not None and a.tsv_dir is not None,"missing pinned metadata inputs")
            plan=metadata_plan(a.api,a.card,a.tsv_dir)
            message=f"METADATA CANDIDATES ONLY: {plan['selectedCount']}; no rights clearance, acquisition, observed runs or holdout"
        with a.output.open("x",encoding="utf-8") as f:
            f.write(json.dumps(plan,ensure_ascii=False,sort_keys=True,indent=2)+"\n")
    except (ValueError,OSError,KeyError,TypeError,OverflowError,StopIteration,RecursionError) as e:
        p.exit(2,"BLOCKED metadata-only planning: "+str(e)+"\n")
    print(message)


if __name__=="__main__":
    main()
