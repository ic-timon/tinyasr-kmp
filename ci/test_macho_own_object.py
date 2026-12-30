"""Synthetic targeted Mach-O diagnostics; no executable or raw symbol output."""
import contextlib
import io
import json
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import archive_diagnostics as d
import archive_structure as a
import macho_own_object as o
import validate as v
from test_archive_structure import ar_member, macho, real_fixture, changed

OWN = b"tinyasr-0123456789abcdef.tinyasr.1111111111111111-cgu.0.rcgu.o"


def own_object():
    # Three sections: code, regular data, and virtual-only zerofill.
    # Every offset is synthetic yet internally consistent; no executable.
    segment_size=72+3*80
    command_bytes=segment_size+24+80+24+16
    fileoff=32+command_bytes
    assert fileoff==488
    segment=struct.pack("<II16sQQQQiiII",0x19,segment_size,b"",0,20,fileoff,12,7,7,3,0)
    def section(name,seg,addr,size,offset,align,reloff,nreloc,flags):
        return struct.pack("<16s16sQQIIIIIIII",name,seg,addr,size,offset,align,reloff,nreloc,flags,0,0,0)
    segment+=section(b"__text",b"__TEXT",0,8,fileoff,2,500,1,0x80000400)
    segment+=section(b"__data",b"__DATA",8,4,496,2,0,0,0)
    segment+=section(b"__bss",b"__DATA",12,8,0,2,0,0,1)
    symtab=struct.pack("<6I",2,24,512,1,528,8)
    dysymtab=struct.pack("<20I",11,80,0,1,1,0,1,0,*([0]*12))
    build=struct.pack("<6I",0x32,24,1,720896,0,0)
    hint=struct.pack("<4I",0x2e,16,508,4)
    head=struct.pack("<8I",0xfeedfacf,0x0100000c,0,1,5,command_bytes,0,0)
    sym=struct.pack("<IBBHQ",1,0xe,1,0,0)
    return head+segment+symtab+dysymtab+build+hint+b"codeCODE"+b"data"+b"\0"*8+b"hint"+sym+b"\0sym\0\0\0\0"


def wrapped_archive(payload=None, names=(OWN,b"other.o")):
    objects=[ar_member(names[0],own_object() if payload is None else payload),
             ar_member(names[1],macho(b"other"))]
    strings=b"_one\0_two\0"
    def index(offsets):
        entries=b"".join(struct.pack("<II",s,o_) for s,o_ in zip((0,5),offsets))
        body=struct.pack("<I",len(entries))+entries+struct.pack("<I",len(strings))+strings
        body+=b"\0"*(-len(body)%8)
        return ar_member(b"__.SYMDEF",body)
    offset=8+len(index((0,0)))
    return b"!<arch>\n"+index((offset,offset+len(objects[0])))+b"".join(objects)


class OwnObjectTest(unittest.TestCase):
    def test_valid_section_categories_nobits_and_symbols(self):
        data=own_object()
        r=o.object_details(data)
        self.assertEqual([s["category"] for s in r["sections"]],["instructions","data","zerofill"])
        code,regular,nobits=r["sections"]
        self.assertEqual(code["file_bytes"],8)
        self.assertEqual(code["contents_sha256"],o.sha(b"codeCODE"))
        self.assertEqual(code["relocations_sha256"],o.sha(b"\0"*8))
        self.assertEqual(code["relocation_count"],1)
        self.assertEqual(regular["file_bytes"],4)
        self.assertEqual(nobits["virtual_size"],8)
        self.assertEqual(nobits["file_bytes"],0)
        self.assertIsNone(nobits["contents_sha256"])
        self.assertEqual(r["symbol_table"]["symbol_count"],1)
        self.assertEqual(r["symbol_table"]["string_table_sha256"],o.sha(b"\0sym\0\0\0\0"))
        self.assertEqual(r["linkedit_data"][0]["sha256"],o.sha(b"hint"))
        self.assertEqual(r["unclaimed_bytes"],0)
        text=json.dumps(r)
        for raw in ("__text","__data","__bss","codeCODE","\\u0000sym"):
            self.assertNotIn(raw,text)

    def test_localize_code_relocation_symbol_command_and_gap_digests(self):
        original=own_object()
        r=o.object_details(original)
        for pos,value,field in ((488,b"x","contents_sha256"),(500,b"x","relocations_sha256")):
            changed_=o.object_details(changed(original,pos,value))
            self.assertNotEqual(changed_["sections"][0][field],r["sections"][0][field])
            self.assertEqual(changed_["sections"][1:],r["sections"][1:])
            self.assertEqual(changed_["sections"][0]["descriptor_sha256"],r["sections"][0]["descriptor_sha256"])
        # Valid string table change and build-version command metadata change.
        mutated=o.object_details(changed(original,529,b"z"))
        self.assertNotEqual(mutated["symbol_table"]["string_table_sha256"],r["symbol_table"]["string_table_sha256"])
        self.assertEqual(mutated["symbol_table"]["sha256"],r["symbol_table"]["sha256"])
        self.assertEqual(mutated["sections"],r["sections"])
        # Build command at 32 + segment312 + symtab24 + dysymtab80.
        mutated=o.object_details(changed(original,32+312+24+80+12,struct.pack("<I",721000)))
        self.assertNotEqual(mutated["load_commands_sha256"],r["load_commands_sha256"])
        self.assertEqual(mutated["sections"],r["sections"])
        # A byte after the claimed ranges must not masquerade as section data.
        gap=o.object_details(original+b"x")
        self.assertEqual(gap["unclaimed_bytes"],1)
        self.assertNotEqual(gap["unclaimed_ranges_sha256"],r["unclaimed_ranges_sha256"])

    def test_unsafe_ranges_duplicate_nobits_and_malformed_commands(self):
        b=own_object()
        first=32+72;second=first+80;third=second+80
        sym=32+312
        dysym=sym+24
        hint=sym+24+80+24
        cases=[
            b[:-1],changed(b,0,struct.pack("<I",0)),
            changed(b,16,struct.pack("<I",999)),changed(b,20,struct.pack("<I",0xffffffff)),
            changed(b,32+4,struct.pack("<I",16)), # segment command too short
            changed(b,32+64,struct.pack("<I",0xffffffff)), # nsects overflow
            changed(b,first+40,struct.pack("<Q",0xffffffffffffffff)), # virtual size overflow
            changed(b,first+48,struct.pack("<I",0)), # data overlaps header
            changed(b,second+48,struct.pack("<I",488)), # overlapping section contents
            changed(b,first+52,struct.pack("<I",63)), # alignment exponent
            changed(b,first+56,struct.pack("<I",488)), # relocation overlaps content
            changed(b,first+60,struct.pack("<I",0xffffffff)),
            changed(b,third+48,struct.pack("<I",488)), # NOBITS must not read data
            changed(b,third+60,struct.pack("<I",1)), # NOBITS reloc count unsupported
            changed(b,second,b[first:first+32]), # duplicate section pair
            changed(b,first,b"../unsafe\0"+b"\0"*6), # unsafe section name
            changed(b,sym+8,struct.pack("<I",488)), # symtab overlaps data
            changed(b,sym+20,struct.pack("<I",0xffffffff)), # bad string bounds
            changed(b,512,struct.pack("<I",8)), # invalid symbol string offset
            changed(b,517,b"\xff"), # invalid symbol section ordinal
            changed(b,dysym+8,struct.pack("<I",2)), # partition outside symbol count
            changed(b,dysym+32,struct.pack("<I",1)), # unsupported auxiliary table
            changed(b,hint,struct.pack("<I",2)), # duplicate symtab command
            changed(b,hint,struct.pack("<I",0xdead)), # unsupported command
            changed(b,hint+8,struct.pack("<I",0xfffffffc)),
        ]
        for i,malformed in enumerate(cases):
            with self.subTest(i=i),self.assertRaises(ValueError):o.object_details(malformed)
        with patch.object(o,"MAX_SECTIONS",2),self.assertRaises(ValueError):o.object_details(b)
        with patch.object(o,"MAX_OBJECT_BYTES",len(b)-1),self.assertRaises(ValueError):o.object_details(b)

    def test_one_segment_and_metadata_outside_declared_extent(self):
        # Distinct segments with disjoint actual file spans and identical
        # virtual 0..4 ranges were accepted by the former per-segment check.
        header_end = 32 + 2*(72+80) + 24
        def segment(name, section, offset):
            return (struct.pack("<II16sQQQQiiII",0x19,152,name,0,4,offset,4,7,7,1,0)
                    + struct.pack("<16s16sQQIIIIIIII",section,name,0,4,offset,2,0,0,0,0,0,0))
        two = (struct.pack("<8I",0xfeedfacf,0x0100000c,0,1,3,header_end-32,0,0)
               + segment(b"__TEXT",b"__text",header_end)
               + segment(b"__DATA",b"__data",header_end+4)
               + struct.pack("<6I",2,24,header_end+8,1,header_end+24,8)
               + b"abcdefgh" + struct.pack("<IBBHQ",1,0xe,1,0,0) + b"\0sym\0\0\0\0")
        with self.assertRaises(ValueError):o.object_details(two)
        original=own_object()
        # Merely extending the segment descriptor into otherwise disjoint
        # metadata never changes individual claimed section spans.
        for size in (20,24,40,48): # relocation, linkedit, symbols, strings
            candidate=changed(original,32+32,struct.pack("<Q",size))
            candidate=changed(candidate,32+48,struct.pack("<Q",size))
            with self.subTest(size=size),self.assertRaises(ValueError):o.object_details(candidate)
        # Permit unclaimed padding inside the declared file extent.
        padded=changed(original,32+72+80+40,struct.pack("<Q",2))
        details=o.object_details(padded)
        self.assertEqual(details["segments"][0]["file_size"],12)
        self.assertEqual(details["unclaimed_bytes"],2)

    def test_unique_target_preserves_existing_reports(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp)
            real_fixture(work,wrapped_archive())
            old=d.inspect_failure(work,v.NATIVE,v.UPSTREAM)
            new=d.inspect_failure(work,v.NATIVE,v.UPSTREAM,own_detail=True)
            self.assertEqual(old,new[:3])
            own=json.loads(new[3])
            self.assertEqual(own["kind"],"UNTRUSTED_OWN_CRATE_OBJECT_DETAIL_ONLY")
            self.assertEqual(own["member_index"],1)
            self.assertEqual(own["member_name_sha256"],o.sha(OWN))
            self.assertEqual(own["object_sha256"],o.sha(own_object()))
            self.assertLessEqual(len(new[3]),o.MAX_REPORT)
            for raw in (str(work),OWN.decode(),"__text","__data","codeCODE","sym\0"):
                self.assertNotIn(raw,new[3])

    def test_missing_duplicate_or_corrupt_target_generic_unavailable(self):
        for data in (wrapped_archive(names=(b"other1.o",b"other2.o")),
                     wrapped_archive(names=(OWN,OWN)),
                     wrapped_archive(changed(own_object(),32+72+48,struct.pack("<I",0)))):
            with self.subTest(length=len(data)),tempfile.TemporaryDirectory() as tmp:
                work=Path(tmp);real_fixture(work,data)
                original,probe,structure,own=d.inspect_failure(work,v.NATIVE,v.UPSTREAM,own_detail=True)
                self.assertIn("UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY",original)
                self.assertIn("UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY",probe)
                self.assertIsNotNone(structure)
                self.assertIsNone(own)
        with patch.object(o,"MAX_REPORT",10),self.assertRaises(ValueError):
            o.report([(1,o.sha(OWN),own_object())],"a"*64)

    def test_compile_failure_own_detail_never_promotes_receipt(self):
        for valid in (True,False):
            with self.subTest(valid=valid),tempfile.TemporaryDirectory() as tmp:
                work=Path(tmp)
                real_fixture(work,wrapped_archive() if valid else wrapped_archive(names=(b"x.o",b"y.o")))
                failure=subprocess.CalledProcessError(17,["kotlin","build"])
                out=io.StringIO()
                with patch.object(v,"preflight"),patch.object(v,"git_snapshot"), \
                     patch.object(v,"run",side_effect=[None,failure]),contextlib.redirect_stdout(out):
                    with self.assertRaises(subprocess.CalledProcessError) as error:
                        v.compile_macos(work,{"KOTLIN_SHARED_CACHE_DIR":str(work/"cache")},work)
                self.assertIs(error.exception,failure)
                self.assertFalse((work/"compile.json").exists())
                log=out.getvalue()
                self.assertNotIn(str(work),log)
                self.assertNotIn(OWN.decode(),log)
                self.assertNotIn("PASS compile",log)
                if valid:self.assertIn("UNTRUSTED_OWN_CRATE_OBJECT_DETAIL_ONLY",log)
                else:self.assertIn("Native own-object diagnostic UNAVAILABLE",log)


if __name__=="__main__":
    unittest.main()
