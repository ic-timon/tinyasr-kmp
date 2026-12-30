#!/usr/bin/env python3
"""G0 experiment only: deterministic AAR JNI relocation, not a release task.

Consumes the *broken* fixture AAR (native files nested in its code JAR) and
writes a separate unsigned AAR. It cannot update or upload a publication.
"""
import argparse
import hashlib
import io
import json
import struct
import zipfile
from pathlib import Path

ABIS = {"arm64-v8a": 183, "x86_64": 62}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def zip_entries(source):
    with zipfile.ZipFile(source) as archive:
        entries = {}
        for member in archive.infolist():
            name = member.filename
            require(not name.startswith("/") and ".." not in Path(name).parts, "unsafe archive entry")
            require(name not in entries, "duplicate archive entry")
            if not member.is_dir():
                entries[name] = archive.read(member)
    return entries


def zip_bytes(entries):
    result = io.BytesIO()
    with zipfile.ZipFile(result, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, data in sorted(entries.items()):
            member = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            member.compress_type = zipfile.ZIP_DEFLATED
            member.create_system = 3
            member.external_attr = 0o100644 << 16
            archive.writestr(member, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    return result.getvalue()


def check_elf(data, expected_machine):
    require(len(data) >= 64 and data[:6] == b"\x7fELF\x02\x01", "expected little endian ELF64")
    require(struct.unpack_from("<H", data, 16)[0] == 3, "expected ET_DYN")
    require(struct.unpack_from("<H", data, 18)[0] == expected_machine, "wrong ELF machine")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    entsize, count = struct.unpack_from("<HH", data, 54)
    require(entsize >= 56 and phoff + entsize * count <= len(data), "bad program headers")
    alignments = []
    for i in range(count):
        at = phoff + i * entsize
        if struct.unpack_from("<I", data, at)[0] == 1:  # PT_LOAD
            offset, vaddr = struct.unpack_from("<QQ", data, at + 8)
            filesz, memsz = struct.unpack_from("<QQ", data, at + 32)
            require(filesz <= memsz and offset + filesz <= len(data), "ELF load segment bounds")
            align = struct.unpack_from("<Q", data, at + 48)[0]
            require(align >= 16384 and (align & (align - 1)) == 0, "LOAD alignment below 16 KiB")
            require(offset % align == vaddr % align, "ELF load segment congruence failure")
            alignments.append(align)
    require(alignments, "no PT_LOAD segments")
    return alignments


def patch(original):
    entries = zip_entries(original)
    require("AndroidManifest.xml" in entries, "not an AAR")
    expected = {f"jni/{abi}/libg0stub.so": machine for abi, machine in ABIS.items()}
    require(not any(k.startswith("jni/") for k in entries), "input AAR already has root JNI")
    jar_names = [k for k in entries if k.endswith(".jar")]
    require(jar_names, "no classes JAR")
    moved = {}
    for name in jar_names:
        jar_entries = zip_entries(io.BytesIO(entries[name]))
        matches = {k: v for k, v in jar_entries.items() if k.startswith("jni/")}
        if not matches:
            continue
        require(not any(k.upper().startswith("META-INF/") and k.upper().endswith((".SF", ".DSA", ".RSA", ".EC"))
                        for k in jar_entries), "refusing signed classes JAR")
        require(set(matches) <= set(expected), "unexpected JNI payload")
        for k, v in matches.items():
            require(k not in moved, "JNI is duplicated")
            moved[k] = v
            del jar_entries[k]
        entries[name] = zip_bytes(jar_entries)
    require(set(moved) == set(expected), "missing ABI entry")
    report = {}
    for path, data in sorted(moved.items()):
        align = check_elf(data, expected[path])
        report[path] = {"size": len(data), "sha256": hashlib.sha256(data).hexdigest(), "p_align": align}
        entries[path] = data
    return zip_bytes(entries), report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    require(not args.output.exists(), "refusing to overwrite an existing file")
    packed, report = patch(args.original)
    args.output.write_bytes(packed)
    print(json.dumps({"output_sha256": hashlib.sha256(packed).hexdigest(), "jni": report}, indent=2))


if __name__ == "__main__":
    main()
