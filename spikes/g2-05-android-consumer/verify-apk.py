#!/usr/bin/env python3
"""Compare the actual APK to the staged unsigned AAR (no Android execution)."""
import argparse
import hashlib
import struct
import zipfile
from pathlib import Path

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("aar",type=Path)
p.add_argument("apk",type=Path)
args=p.parse_args()
expected={"lib/arm64-v8a/libtinyasr-jni.so","lib/x86_64/libtinyasr-jni.so"}
with zipfile.ZipFile(args.apk) as apk, zipfile.ZipFile(args.aar) as aar, args.apk.open("rb") as stream:
    assert len(apk.namelist())==len(set(apk.namelist()))
    assert len(aar.namelist())==len(set(aar.namelist()))
    libs=[i for i in apk.infolist() if not i.is_dir() and i.filename.startswith("lib/")]
    assert {i.filename for i in libs}==expected
    assert {i.filename for i in aar.infolist() if not i.is_dir() and i.filename.startswith("jni/")}=={n.replace("lib/","jni/",1) for n in expected}
    for i in libs:
        data=apk.read(i)
        assert i.compress_type==zipfile.ZIP_STORED and data==aar.read(i.filename.replace("lib/","jni/",1))
        stream.seek(i.header_offset); header=stream.read(30)
        assert header[:4]==b"PK\x03\x04"
        name_len, extra_len=struct.unpack_from("<HH",header,26)
        offset=i.header_offset+30+name_len+extra_len
        assert offset % 16384==0
        print(i.filename,len(data),hashlib.sha256(data).hexdigest(),"payload offset",offset)
    dex=[apk.read(n) for n in apk.namelist() if n.endswith(".dex")]
    for name in (b"Lio/github/ictimon/tinyasr/internal/jni/AndroidRuntime;",b"Lio/github/ictimon/tinyasr/internal/jni/AndroidTransport;",b"Lio/github/ictimon/tinyasr/internal/jni/JniBindings;"):
        assert any(name in d for d in dex),name
    assert not any(b"Lio/github/ictimon/tinyasr/internal/jni/JvmRuntime;" in d or b"JniTestBindings" in d for d in dex)
    assert not any(n.endswith((".tzf",".onnx",".tpar",".dylib",".a")) for n in apk.namelist())
print("PASS exact both APK ABI payload bytes and 16 KiB data offsets, Android classes only")
