"""Synthetic byte structures only: no archive extraction, tools or execution."""
import base64
import contextlib
import hashlib
import io
import json
import os
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import archive_diagnostics as d
import archive_structure as s
import validate as v
from test_archive_diagnostics import fixture


def ar_member(name, payload, *, extended=True, timestamp=b"0"):
    if extended:
        block = name + b"\0" * (-len(name) % 4)
        field = ("#1/" + str(len(block))).encode()
    else:
        block = b""
        field = name
    body = block + payload
    header = (field.ljust(16, b" ") + timestamp.ljust(12, b" ")
              + b"0".ljust(6, b" ") + b"0".ljust(6, b" ")
              + b"644".ljust(8, b" ") + str(len(body)).encode().ljust(10, b" ") + b"`\n")
    assert len(header) == 60
    return header + body + (b"\n" if len(body) % 2 else b"")


def macho(tail=b"abc"):
    # Synthetic Mach-O64 object header and one bounded UUID load command.
    # This is a structure test, not a valid executable or linkable object.
    return (struct.pack("<8I", 0xfeedfacf, 0x0100000c, 0, 1, 1, 24, 0, 0)
            + struct.pack("<II", 0x1b, 24) + b"\0"*16 + tail)


def ar_fixture(names=(b"alpha.o", b"beta.o"), *, index_name=b"__.SYMDEF"):
    objects = [ar_member(name,macho(bytes([97+i])*3)) for i,name in enumerate(names)]
    symbols = b"_alpha\0_beta\0"
    def index(offsets):
        entries = b"".join(struct.pack("<II", s, o) for s,o in zip((0,7),offsets))
        payload = struct.pack("<I",len(entries))+entries+struct.pack("<I",len(symbols))+symbols
        payload += b"\0"*(-len(payload)%8)
        return ar_member(index_name,payload)
    offset = 8+len(index((0,0)))
    item_offsets = (offset,offset+len(objects[0]))
    return b"!<arch>\n"+index(item_offsets)+b"".join(objects)


def locations(data):
    result=[]; offset=8
    while offset<len(data):
        header=data[offset:offset+60];size=int(header[48:58]);n=int(header[:16].strip()[3:])
        result.append((offset,offset+60+n,offset+60+size))
        offset+=60+size+size%2
    return result


def changed(data,offset,value):
    result=bytearray(data);result[offset:offset+len(value)]=value
    return bytes(result)


def report(data, objects=2):
    return json.loads(s.structure_report(data,objects,
        {"size":len(data),"sha256":hashlib.sha256(data).hexdigest()},"a"*64))


def unpack_tag(row):
    encoded=row[1]
    decoded=base64.urlsafe_b64decode(encoded+"=")
    assert len(decoded)==32
    return [decoded[i:i+8] for i in range(0,32,8)]


def real_fixture(work, data=None):
    path,manifest=fixture(work)
    if data is None:data=ar_fixture()
    (path/"libtinyasr.a").write_bytes(data)
    manifest["members"]=2
    manifest["files"]["libtinyasr.a"]={"size":len(data),"sha256":hashlib.sha256(data).hexdigest()}
    (path/"manifest.json").write_bytes(d.canonical(manifest))
    return path,manifest


class ArchiveStructureTest(unittest.TestCase):
    def test_exact_bounded_index_and_group_and_member_locations(self):
        data=ar_fixture();r=report(data)
        self.assertEqual(r["kind"],"UNTRUSTED_ARCHIVE_STRUCTURE_ONLY")
        self.assertEqual(r["member_count_including_index"],3)
        self.assertEqual(r["object_count"],2)
        self.assertEqual(r["index"]["entries"],2)
        self.assertEqual(r["index"]["string_table_bytes"],13)
        self.assertEqual(len(r["groups"]),1)
        self.assertEqual(len(r["member_tags_by_index"]),3)
        self.assertEqual(len(unpack_tag(r["member_tags_by_index"][1])),4)
        full=json.dumps(r)
        for hidden in ("alpha.o","beta.o","_alpha","_beta","PASS","\nabc"):
            self.assertNotIn(hidden,full)
        locations_=locations(data)
        header,start,end=locations_[1]
        # Payload-only, ar timestamp-only, Mach-O UUID metadata, and name-only.
        for label,other,changed_fields,indices in (
            ("payload",changed(data,end-1,b"z"),{"payload"},{2}),
            ("header",changed(data,header+16,b"1"),{"ar_header"},{1}),
            ("metadata",changed(data,start+40,b"x"),{"metadata","payload"},{2,3}),
            ("name",changed(data,header+60,b"z"),{"name","ar_header"},{0,1}),
        ):
            with self.subTest(label=label):
                rr=report(other)
                self.assertEqual({k for k in s.FIELDS if r["aggregate_sha256"][k]!=rr["aggregate_sha256"][k]},changed_fields)
                self.assertEqual({k for k in s.FIELDS if r["groups"][0]["sha256"][k]!=rr["groups"][0]["sha256"][k]},changed_fields)
                self.assertEqual({i for i,(a,b) in enumerate(zip(r["member_tags_by_index"],rr["member_tags_by_index"])) if a!=b},{1})
                self.assertEqual({i for i,(a,b) in enumerate(zip(unpack_tag(r["member_tags_by_index"][1]),
                    unpack_tag(rr["member_tags_by_index"][1]))) if a!=b},indices)
        # Valid symbol-string mutation affects index representation only.
        index_start=locations_[0][1]
        other=changed(data,index_start+4+16+4+1,b"z")
        rr=report(other)
        self.assertEqual({i for i,(a,b) in enumerate(zip(r["member_tags_by_index"],rr["member_tags_by_index"])) if a!=b},{0})
        self.assertNotEqual(r["index"]["string_table_sha256"],rr["index"]["string_table_sha256"])
        self.assertEqual(r["index"]["ranlib_table_sha256"],rr["index"]["ranlib_table_sha256"])

    def test_malformed_ar_names_fields_padding_and_bounds(self):
        data=ar_fixture();header,start,end=locations(data)[1]
        for malformed in (
            b"!<thin>\n"+data[8:],data[:-1],data[:25],data+b"x",
            changed(data,header+58,b"??"),changed(data,header+28,b"x"),
            changed(data,header+40,b"9"),changed(data,header+48,b"-1"),
            changed(data,header,b"#1/99999999999  "),changed(data,header,b"#1/0".ljust(16,b" ")),
            changed(data,header+61,b"\0"),changed(data,end,b"x"),
            ar_fixture((b"../evil.o",b"beta.o")),ar_fixture((b"/absolute.o",b"beta.o")),
            ar_fixture((b"dir\\evil.o",b"beta.o")),ar_fixture((b".",b"beta.o")),
            ar_fixture(index_name=b"__.SYMDEF_64"),ar_fixture(index_name=b"//"),
            b"!<arch>\n"+ar_member(b"no_index.o",macho()),
            data+data[8:locations(data)[1][0]], # second index
        ):
            with self.subTest(length=len(malformed)),self.assertRaises(ValueError):
                s.parse(malformed,2)
        with patch.object(s,"MAX_BYTES",len(data)-1), self.assertRaises(ValueError):s.parse(data,2)
        with patch.object(s,"MAX_MEMBERS",2), self.assertRaises(ValueError):s.parse(data,2)
        with self.assertRaises(ValueError):s.parse(data,1)

    def test_corrupt_index_and_macho_member_rejected(self):
        data=ar_fixture();loc=locations(data);idx=loc[0][1];start=loc[1][1]
        mutations=(
            (idx,3), (idx+4,100000), (idx+8,1), (idx+20,0xffffffff),
            (start,0), (start+4,7), (start+12,2), (start+16,999),
            (start+20,7), (start+32,0), (start+36,0), (start+36,7), (start+36,999999),
        )
        for offset,value in mutations:
            with self.subTest(offset=offset,value=value),self.assertRaises(ValueError):
                s.parse(changed(data,offset,struct.pack("<I",value)),2)
        with self.assertRaises(ValueError):s.parse(changed(data,idx+24+12,b"x"),2) # no string terminator
        with self.assertRaises(ValueError):s.parse(changed(data,loc[0][2]-1,b"x"),2) # index padding

    def test_report_bound_and_candidate_identity(self):
        data=ar_fixture();identity={"size":len(data),"sha256":hashlib.sha256(data).hexdigest()}
        full=s.structure_report(data,2,identity,"a"*64)
        with patch.object(s,"MAX_REPORT",len(full)-1):
            compact=json.loads(s.structure_report(data,2,identity,"a"*64))
            self.assertIsNone(compact["member_tags_by_index"])
            self.assertEqual(compact["member_tags_status"],"OMITTED_REPORT_BOUND")
            self.assertEqual(compact["aggregate_sha256"],json.loads(full)["aggregate_sha256"])
        with patch.object(s,"MAX_REPORT",10),self.assertRaises(ValueError):
            s.structure_report(data,2,identity,"a"*64)
        for bad in ({"size":len(data),"sha256":"0"*64},identity|{"path":"/private"}):
            with self.assertRaises(ValueError):s.structure_report(data,2,bad,"a"*64)

    def test_detail_reports_preserve_input_schema_and_no_unsafe_values(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp);path,manifest=real_fixture(work)
            original=d.inspect(work,v.NATIVE,v.UPSTREAM)
            old,probe,structure=d.inspect_failure(work,v.NATIVE,v.UPSTREAM)
            self.assertEqual(old,original)
            pr=json.loads(probe)
            self.assertEqual(pr["kind"],"UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY")
            self.assertEqual(pr["tools"],manifest["probe_identity"]["tools"])
            self.assertEqual(pr["link_deps"],manifest["probe_identity"]["link_deps"])
            self.assertLessEqual(len(probe)+len(structure),32*1024)
            self.assertEqual(json.loads(structure)["kind"],"UNTRUSTED_ARCHIVE_STRUCTURE_ONLY")
            self.assertNotIn(str(work),old+probe+structure)
            # Malformed structure with consistent digest: original and probe
            # fingerprints still available, no unsafe partial structure log.
            real=path/"libtinyasr.a"
            data=real.read_bytes()[:-1];real.write_bytes(data)
            manifest["files"]["libtinyasr.a"]={"size":len(data),"sha256":hashlib.sha256(data).hexdigest()}
            (path/"manifest.json").write_bytes(d.canonical(manifest))
            old,probe,structure=d.inspect_failure(work,v.NATIVE,v.UPSTREAM)
            self.assertIn("UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY",old)
            self.assertIn("UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY",probe)
            self.assertIsNone(structure)

    def test_detail_reader_rejects_missing_symlink_fifo_and_oversize(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp)
            with self.assertRaises(OSError):d.inspect_failure(work,v.NATIVE,v.UPSTREAM)
            path,_=real_fixture(work)
            for name in ("manifest.json","libtinyasr.a"):
                p=path/name;backup=path/(name+".real")
                p.rename(backup);p.symlink_to(backup)
                with self.assertRaises(ValueError):d.inspect_failure(work,v.NATIVE,v.UPSTREAM)
                p.unlink();os.mkfifo(p)
                with self.assertRaises(ValueError):d.inspect_failure(work,v.NATIVE,v.UPSTREAM)
                p.unlink();backup.rename(p)
            archive=path/"libtinyasr.a"
            with archive.open("wb") as f:f.truncate(d.MAX_ARCHIVE+1)
            with self.assertRaises(ValueError):d.inspect_failure(work,v.NATIVE,v.UPSTREAM)

    def test_compile_failed_path_emits_three_reports_still_original_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp);real_fixture(work)
            failure=subprocess.CalledProcessError(17,["kotlin","build"])
            out=io.StringIO()
            with patch.object(v,"preflight"),patch.object(v,"git_snapshot"), \
                 patch.object(v,"run",side_effect=[None,failure]),contextlib.redirect_stdout(out):
                with self.assertRaises(subprocess.CalledProcessError) as error:
                    v.compile_macos(work,{"KOTLIN_SHARED_CACHE_DIR":str(work/"cache")},work)
            self.assertIs(error.exception,failure)
            self.assertEqual(error.exception.returncode,17)
            self.assertFalse((work/"compile.json").exists())
            log=out.getvalue()
            for label in ("UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY","UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY","UNTRUSTED_ARCHIVE_STRUCTURE_ONLY"):
                self.assertEqual(log.count(label),1)
            for forbidden in (str(work),"alpha.o","beta.o","_alpha","PASS compile"):
                self.assertNotIn(forbidden,log)


if __name__=="__main__":
    unittest.main()
