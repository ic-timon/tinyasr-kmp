"""Synthetic-only new manifest/score tests; no device or asset acquisition."""
import copy
import json
import subprocess
import sys
import tempfile
from pathlib import Path
import unittest
from unittest.mock import patch

import corpus_prereg as p


def h(x):
    return p.raw_sha(x)


def source(name="public-example",domain="synthetic-study"):
    return dict(id=name,revision="a"*40,metadataSha256=h(name+"metadata"),
                licenseEvidenceSha256=h(name+"license"),identityDomain=domain)


def row(tag,partition="calibration",language="en",src=None):
    src=src or source()
    sentence="example "+tag
    norm=sentence
    return dict(itemKey=h(tag),source=src["id"],sourceRevision=src["revision"],sourceSplit="test" if partition=="holdout" else "dev",
                partition=partition,language=language,frames=16000,
                sourceItemSha256=h(tag+"source"),sourceGroupKey=h(tag+"group"),parallelTextKey=h(tag+"parallel"),
                speakerKey=h(tag+"speaker"),sessionKey=h(tag+"session"),audioSha256=h(tag+"audio"),pcmSha256=h(tag+"pcm"),
                audioLicense="CC-BY-4.0",textLicense="CC-BY-SA-4.0",rightsEvidenceSha256=h(tag+"rights"),
                contentReviewSha256=h(tag+"review"),referenceKind="human-reviewed",rawReferenceSha256=h(sentence),
                sourceNormalizedSha256=h(norm),scoringReferenceSha256=p.score_ref_sha(sentence,language),
                referenceEvidenceSha256=h(tag+"reference-evidence"),condition="clean",conditionEvidenceSha256=h(tag+"condition"),
                timingKind="missing",timingEvidenceSha256=None)


def manifest(*items,sources=None):
    return dict(schema=1,kind="DECLARED_PREREG_DRAFT_ONLY",version="test-v1",sources=sources or [source()],items=list(items))


def tsv(rows):
    return "".join(f"{ident}\t{file}.wav\t{raw}\t{norm}\tchars\t{frames}\tX\n"
                   for ident,file,raw,norm,frames in rows).encode()


class CorpusPreregTest(unittest.TestCase):
    def test_synthetic_select_determinism_strata_and_no_raw(self):
        candidates={}
        for i,locale in enumerate(p.LANGS):
            rows=[(100*i+j+1,10000*i+j+1,"draft "+str(100*i+j),"draft "+str(100*i+j),
                   [64000,160000,320000][j//6]) for j in range(18)]
            candidates[locale]=p.parse_tsv(tsv(rows))
        first=p.candidate_selection(candidates,{1,101,201},per_bin=4)
        self.assertEqual(first,p.candidate_selection({k:list(reversed(v)) for k,v in candidates.items()},
                                                    {1,101,201},per_bin=4))
        self.assertEqual(len(first),36)
        self.assertEqual(len({x["sentenceId"] for x in first}),36)
        self.assertTrue(all(x["speakerKey"] is None and x["condition"]=="unmeasured"
                            and x["rights"]=="PENDING_ITEM_REVIEW" and "raw" not in x for x in first))
        self.assertFalse({1,101,201}&{x["sentenceId"] for x in first})
        with self.assertRaises(ValueError):p.candidate_selection(candidates,set(),per_bin=7)

    def test_tsv_literal_quotes_unsafe_duplicate_and_invalid_rows(self):
        rows=[(1,123,'"quoted" text','quoted text',16000)]
        out=p.parse_tsv(tsv(rows))
        self.assertEqual(out[0]["raw"],'"quoted" text')
        self.assertEqual(out[0]["rawReferenceSha256"],h('"quoted" text'))
        for bad in (tsv(rows+[(2,123,"b","b",1)]),tsv([(1,"../bad","x","x",1)]),
                    tsv([(1,123,"","",1)]),tsv([(1,123,"x","x",0)]),b"bad\trow\n"):
            with self.subTest(length=len(bad)),self.assertRaises(ValueError):p.parse_tsv(bad)

    def test_declared_manifest_and_text_adapter_no_acceptance(self):
        a,b=row("one"),row("two","holdout")
        m=manifest(a,b)
        self.assertEqual(len(p.validate_manifest(m)),2)
        result=p.draft_text_score(m,a["itemKey"],"example one","example one","example won")
        self.assertEqual(result["score"]["WER"]["errors"],1)
        self.assertEqual(result["acceptance"],"NOT_EVALUATED")
        self.assertEqual(result["timing"],"NOT_MEASURED")
        for ref,norm in (("wrong","example one"),("example one","wrong")):
            with self.assertRaises(ValueError):p.draft_text_score(m,a["itemKey"],ref,norm,"example won")
        with self.assertRaises(ValueError):p.draft_text_score(m,b["itemKey"],"example two","example two","example two")

    def test_cli_draft_structure_only_and_invalid_never_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            d=Path(tmp); inp=d/"manifest"; out=d/"receipt"
            inp.write_text(json.dumps(manifest(row("one"))))
            command=[sys.executable,str(p.ROOT/"corpus_prereg.py"),"--validate-draft",str(inp),"--output",str(out)]
            result=subprocess.run(command,capture_output=True,text=True)
            self.assertEqual(result.returncode,0,result.stderr)
            receipt=json.loads(out.read_text())
            self.assertEqual(receipt["kind"],"DECLARED_DRAFT_STRUCTURE_ONLY")
            self.assertEqual(receipt["independentEvidence"],"NOT_VERIFIED")
            self.assertEqual(receipt["acceptance"],"NOT_EVALUATED")
            self.assertEqual(receipt["missingMetadata"]["timingEvidenceSha256"],1)
            out.unlink();inp.write_text('{"schema":1,"schema":1}')
            result=subprocess.run(command,capture_output=True,text=True)
            self.assertEqual(result.returncode,2);self.assertFalse(out.exists())

    def test_source_revision_rights_schema_rejections(self):
        for field,value in (("sourceRevision","main"),("audioLicense","CC-BY-NC-4.0"),
                            ("textLicense","unknown"),("conditionEvidenceSha256",None),
                            ("timingKind","human-word"),("pcmSha256","wrong"),("frames",True),
                            ("itemKey","person-name"),("referenceEvidenceSha256",None),
                            ("speakerKey","unverified"),("condition",["clean"])):
            a=row("one");a[field]=value
            with self.subTest(field=field),self.assertRaises(ValueError):p.validate_manifest(manifest(a))
        s=source();s["revision"]="latest"
        a=row("one",src=s)
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a,sources=[s]))
        a=row("one");a["rawText"]="not a allowed field"
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a))

    def test_metadata_unknown_development_not_holdout(self):
        a=row("one")
        for k in ("speakerKey","sessionKey","audioSha256","pcmSha256","rightsEvidenceSha256","contentReviewSha256"):
            a[k]=None
        a.update(condition="unmeasured",conditionEvidenceSha256=None,referenceKind="source-script")
        self.assertEqual(len(p.validate_manifest(manifest(a))),1)
        with self.assertRaises(ValueError):p.draft_text_score(manifest(a),a["itemKey"],"example one","example one","x")
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a,row("two","holdout")))

    def test_duplicate_and_split_isolation(self):
        a=row("one")
        for k in ("speakerKey","sessionKey","sourceGroupKey","parallelTextKey","rawReferenceSha256",
                  "sourceNormalizedSha256","scoringReferenceSha256","sourceItemSha256","audioSha256","pcmSha256"):
            b=row("two","holdout");b[k]=a[k]
            with self.subTest(key=k),self.assertRaises(ValueError):p.validate_manifest(manifest(a,b))
        # Cannot assume different source namespaces ensure disjoint identity.
        s=source("other","another-domain")
        with self.assertRaises(ValueError):
            p.validate_manifest(manifest(a,row("three","holdout",src=s),sources=[source(),s]))
        b=row("two","holdout");b["sourceSplit"]="dev"
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a,b))

    def test_test_reserved_and_holdout_requires_calibration(self):
        a=row("one");a["sourceSplit"]="test"
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a))
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a,row("two","holdout")))
        with self.assertRaises(ValueError):p.validate_manifest(manifest(row("two","holdout")))
        self.assertEqual(len(p.validate_manifest(manifest(row("one")))),1)

    def test_empty_speech_reference_and_primary_denominator(self):
        for field in ("rawReferenceSha256","sourceNormalizedSha256","scoringReferenceSha256"):
            a=row("one")
            a[field]=p.score_ref_sha("","en") if field=="scoringReferenceSha256" else h("")
            with self.subTest(field=field),self.assertRaises(ValueError):
                p.validate_manifest(manifest(a))
        for text in (""," !? "):
            a=row("one")
            a.update(rawReferenceSha256=h(text),sourceNormalizedSha256=h(text),
                     scoringReferenceSha256=p.score_ref_sha(text,"en"))
            with self.assertRaises(ValueError):p.draft_text_score(manifest(a),a["itemKey"],text,text,"x")
        a=row("one")
        with patch.object(p.quality,"metric_pair",return_value={"WER":{"referenceTokens":0}}):
            with self.assertRaises(ValueError):
                p.draft_text_score(manifest(a),a["itemKey"],"example one","example one","x")

    def test_utf8_reference_domain_shared_across_distinct_rows(self):
        a=row("one")
        # Same row equality of raw and source-normalized UTF-8 is legitimate.
        self.assertEqual(a["rawReferenceSha256"],a["sourceNormalizedSha256"])
        self.assertEqual(len(p.validate_manifest(manifest(a))),1)
        for partition in ("calibration","holdout"):
            b=row("two",partition);b["sourceNormalizedSha256"]=a["rawReferenceSha256"]
            with self.assertRaises(ValueError):p.validate_manifest(manifest(a,b))
            b=row("two",partition);b["rawReferenceSha256"]=a["sourceNormalizedSha256"]
            with self.assertRaises(ValueError):p.validate_manifest(manifest(a,b))

    def test_selector_dedup_utf8_reference_fields(self):
        candidates={}
        for i,locale in enumerate(p.LANGS):
            rows=[(100*i+j+1,10000*i+j+1,"raw "+str(100*i+j),"norm "+str(100*i+j),
                   [64000,160000,320000][j//6]) for j in range(18)]
            if locale=="en_us":
                ident,file,raw,_,frames=rows[1]
                rows[1]=(ident,file,raw,rows[0][2],frames)
            candidates[locale]=p.parse_tsv(tsv(rows))
        selection=p.candidate_selection(candidates,set(),per_bin=5)
        all_hashes=set()
        for r in selection:
            keys={r["rawReferenceSha256"],r["sourceNormalizedSha256"]}
            self.assertFalse(keys & all_hashes)
            all_hashes.update(keys)
        chosen={r["sentenceId"] for r in selection}
        self.assertEqual(len({1,2}&chosen),1)

    def test_canonical_metadata_source_alias_refused(self):
        a=source();b=source("alias","other-domain")
        b["metadataSha256"]=a["metadataSha256"]
        for field,value in (("identityDomain","other-domain"),("licenseEvidenceSha256",h("conflict")),
                            ("revision","b"*40)):
            c=dict(b);c[field]=value
            with self.subTest(field=field),self.assertRaises(ValueError):
                p.validate_manifest(manifest(row("one",src=a),row("two",src=c),sources=[a,c]))
        distinct=source("distinct","other-domain")
        self.assertEqual(len(p.validate_manifest(manifest(row("one",src=a),row("two",src=distinct),
                                                        sources=[a,distinct]))),2)

    def test_no_speech_reference_not_faked(self):
        a=row("zero",language=None)
        a.update(referenceKind="synthetic-empty",condition="no-speech",speakerKey=None,sessionKey=None,
                 textLicense=None,rawReferenceSha256=h(""),sourceNormalizedSha256=h(""),
                 scoringReferenceSha256=p.score_ref_sha("",None))
        self.assertEqual(len(p.validate_manifest(manifest(a))),1)
        a["rawReferenceSha256"]=h("invented")
        with self.assertRaises(ValueError):p.validate_manifest(manifest(a))

if __name__=="__main__": unittest.main()
