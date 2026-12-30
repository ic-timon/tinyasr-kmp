"""Bounded diagnostic for a known own-crate ARM64 Mach-O object; no execution."""
import hashlib
import json
import re
import struct

MAX_OBJECT_BYTES = 16 * 1024 * 1024
MAX_REPORT = 16 * 1024
MAX_COMMANDS = 64
MAX_SECTIONS = 64
MAX_SYMBOLS = 100000
MAX_U64 = (1 << 64) - 1
LC_SEGMENT_64 = 0x19
LC_SYMTAB = 0x2
LC_DYSYMTAB = 0xb
LC_BUILD_VERSION = 0x32
LC_UUID = 0x1b
LINKEDIT_COMMANDS = {0x29, 0x2e}  # LC_DATA_IN_CODE, LC_LINKER_OPTIMIZATION_HINT
ZERO_TYPES = {0x1, 0xc, 0x12}  # S_ZEROFILL, S_GB_ZEROFILL, S_THREAD_LOCAL_ZEROFILL
NAME = re.compile(rb"[A-Za-z0-9_.$+\-]+")


def require(ok):
    if not ok:
        raise ValueError("unsupported or invalid own object structure")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def fingerprint(value):
    return sha((json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False) + "\n").encode())


def name_field(field, *, empty=False):
    name = field.rstrip(b"\0")
    require((empty and not name) or (name not in (b".", b"..") and NAME.fullmatch(name) is not None))
    return name


def bounded_end(offset, length, limit, minimum=0):
    require(minimum <= offset <= limit and 0 <= length <= limit - offset)
    return offset + length


def disjoint(ranges):
    ordered = sorted((start, end) for start, end in ranges if start != end)
    require(all(a[1] <= b[0] for a, b in zip(ordered, ordered[1:])))
    return ordered


def section_category(segment, section, flags):
    if (flags & 0xff) in ZERO_TYPES:
        return "zerofill"
    if segment == b"__LLVM":
        return "llvm_metadata"
    if segment in (b"__DWARF", b"__LD") or section in (b"__eh_frame", b"__compact_unwind"):
        return "metadata"
    if flags & (0x80000000 | 0x400):
        return "instructions"
    if segment in (b"__TEXT", b"__DATA", b"__DATA_CONST"):
        return "data"
    return "other"


def object_details(payload):
    require(32 <= len(payload) <= MAX_OBJECT_BYTES)
    raw = memoryview(payload)
    magic, cpu, _, filetype, ncmds, sizeofcmds, _, _ = struct.unpack_from("<8I", raw)
    require(magic == 0xfeedfacf and cpu == 0x0100000c and filetype == 1
            and 0 < ncmds <= MAX_COMMANDS and sizeofcmds % 8 == 0)
    header_end = bounded_end(32, sizeofcmds, len(raw))
    ranges = [(0, header_end)]
    segment_ranges = []
    metadata_ranges = []
    segments = []
    sections = []
    commands = []
    section_names = set()
    seen_commands = set()
    symtab = None
    dysymtab = None
    linkedit = []
    cursor = 32

    def file_span(offset, size, *, section=False):
        if size == 0:
            require(offset == 0)
            return raw[0:0]
        end = bounded_end(offset, size, len(raw), header_end)
        ranges.append((offset, end))
        if not section:
            metadata_ranges.append((offset, end))
        return raw[offset:end]

    for _ in range(ncmds):
        require(cursor + 8 <= header_end)
        command, cmdsize = struct.unpack_from("<II", raw, cursor)
        require(cmdsize >= 8 and cmdsize % 8 == 0 and cursor + cmdsize <= header_end)
        require(command not in seen_commands)
        seen_commands.add(command)
        cmd = raw[cursor:cursor + cmdsize]
        commands.append({"id": command, "size": cmdsize, "sha256": sha(cmd)})
        if command == LC_SEGMENT_64:
            require(cmdsize >= 72)
            _, _, segfield, vmaddr, vmsize, fileoff, filesize, _, _, nsects, flags = struct.unpack_from(
                "<II16sQQQQiiII", cmd)
            segname = name_field(segfield, empty=True)
            require(0 < nsects <= MAX_SECTIONS-len(sections)
                    and cmdsize == 72 + 80*nsects and filesize <= vmsize)
            vmend = bounded_end(vmaddr, vmsize, MAX_U64)
            if filesize:
                fileend = bounded_end(fileoff, filesize, len(raw), header_end)
                segment_ranges.append((fileoff, fileend))
            else:
                require(fileoff == 0)
                fileend = 0
            segments.append({"name_sha256": sha(segname), "virtual_size": vmsize,
                             "file_offset": fileoff, "file_size": filesize, "flags": flags,
                             "section_count": nsects, "descriptor_sha256": sha(cmd[:72])})
            virtual_ranges = []
            for i in range(nsects):
                descriptor = cmd[72+80*i:72+80*(i+1)]
                (sectfield, sectionsegfield, addr, size, offset, align, reloff,
                 nreloc, sectionflags, _, _, _) = struct.unpack("<16s16sQQIIIIIIII", descriptor)
                sectname = name_field(sectfield)
                sectionseg = name_field(sectionsegfield)
                pair = (sectionseg, sectname)
                require(pair not in section_names and (not segname or segname == sectionseg)
                        and 0 <= align <= 31 and addr % (1 << align) == 0)
                section_names.add(pair)
                end = bounded_end(addr, size, vmend, vmaddr)
                virtual_ranges.append((addr, end))
                category = section_category(sectionseg, sectname, sectionflags)
                if category == "zerofill":
                    # Mach-O NOBITS has virtual bytes but no file payload;
                    # never read offset zero/header as section contents.
                    require(offset == 0 and nreloc == 0 and reloff == 0)
                    filebytes, contents = 0, None
                elif size:
                    bounded_end(offset, size, fileend, fileoff)
                    filebytes, contents = size, sha(file_span(offset, size, section=True))
                else:
                    require(offset == 0 or fileoff <= offset <= fileend)
                    filebytes, contents = 0, sha(b"")
                require(nreloc <= MAX_OBJECT_BYTES // 8 and (nreloc == 0 or reloff % 4 == 0))
                reloc = file_span(reloff, nreloc*8)
                sections.append({
                    "segment_name_sha256": sha(sectionseg),
                    "section_name_sha256": sha(sectname),
                    "category": category, "flags": sectionflags, "alignment_power": align,
                    "virtual_size": size, "file_offset": offset, "file_bytes": filebytes,
                    "contents_sha256": contents,
                    "relocation_offset": reloff, "relocation_count": nreloc,
                    "relocations_sha256": sha(reloc),
                    "descriptor_sha256": sha(descriptor),
                })
            disjoint(virtual_ranges)
        elif command == LC_SYMTAB:
            require(cmdsize == 24)
            _, _, symoff, nsyms, stroff, strsize = struct.unpack("<6I", cmd)
            require(0 < nsyms <= MAX_SYMBOLS and strsize > 0 and symoff % 4 == 0)
            symbols = file_span(symoff, nsyms*16)
            strings = file_span(stroff, strsize)
            require(strings[-1] == 0)
            # Validate string offsets and section ordinals only; never output
            # raw symbol names or try to resolve a symbol.
            symtab = (symoff, nsyms, stroff, strsize, symbols, strings)
        elif command == LC_DYSYMTAB:
            require(cmdsize == 80)
            values = struct.unpack("<20I", cmd)[2:]
            # The known own-crate MH_OBJECT has no auxiliary dysymtab
            # tables. Unsupported additional tables fail rather than
            # following offsets with unimplemented semantics.
            require(not any(values[6:]))
            dysymtab = values[:6]
        elif command == LC_BUILD_VERSION:
            require(cmdsize >= 24)
            ntools = struct.unpack_from("<I", cmd, 20)[0]
            require(ntools <= 16 and cmdsize == 24+8*ntools)
        elif command == LC_UUID:
            require(cmdsize == 24)
        elif command in LINKEDIT_COMMANDS:
            require(cmdsize == 16)
            _, _, offset, size = struct.unpack("<4I", cmd)
            linkedit.append({"id": command, "file_offset": offset, "file_bytes": size,
                             "sha256": sha(file_span(offset,size))})
        else:
            require(False)  # unsupported own-object command; no raw output
        cursor += cmdsize
    require(cursor == header_end and bool(segments) and bool(sections) and symtab is not None)
    # The pinned own-crate MH_OBJECT uses exactly one segment. Its
    # declared file extent may contain section padding, but cannot
    # claim disjoint relocation, symbol/string or linkedit metadata.
    disjoint(segment_ranges + metadata_ranges)
    symoff,nsyms,stroff,strsize,symbols,strings = symtab
    for i in range(nsyms):
        strx, _, sect, _, _ = struct.unpack_from("<IBBHQ", symbols, i*16)
        require(strx < strsize and sect <= len(sections))
    if dysymtab is not None:
        partitions = [(start, bounded_end(start, count, nsyms))
                      for start,count in zip(dysymtab[::2],dysymtab[1::2])]
        disjoint(partitions)
    claimed = disjoint(ranges)
    gaps = []
    end = 0
    for start,next_end in claimed:
        if end < start:
            gaps.append((end,start-end,sha(raw[end:start])))
        end = next_end
    if end < len(raw):
        gaps.append((end,len(raw)-end,sha(raw[end:])))
    return {
        "object_header_sha256": sha(raw[:32]),
        "load_commands_sha256": sha(raw[32:header_end]),
        "load_commands": commands,
        "segments": segments,
        "sections": sections,
        "section_aggregate_sha256": {
            field: fingerprint([section[field] for section in sections])
            for field in ("descriptor_sha256","contents_sha256","relocations_sha256")
        },
        "symbol_table": {
            "symbol_count": nsyms, "file_offset": symoff, "file_bytes": nsyms*16,
            "sha256": sha(symbols), "string_table_offset": stroff, "string_table_bytes": strsize,
            "string_table_sha256": sha(strings),
        },
        "linkedit_data": linkedit,
        "unclaimed_range_count": len(gaps), "unclaimed_bytes": sum(g[1] for g in gaps),
        "unclaimed_ranges_sha256": fingerprint(gaps),
    }


def report(matches, input_key):
    require(len(matches) == 1)
    index, name_digest, payload = matches[0]
    require(type(index) is int and 0 <= index < 512 and 32 <= len(payload) <= MAX_OBJECT_BYTES
            and type(name_digest) is str
            and re.fullmatch(r"[0-9a-f]{64}", name_digest) is not None
            and type(input_key) is str and re.fullmatch(r"[0-9a-f]{64}", input_key) is not None)
    result = {
        "kind": "UNTRUSTED_OWN_CRATE_OBJECT_DETAIL_ONLY",
        "candidate_input_key": input_key,
        "member_index": index, "member_name_sha256": name_digest,
        "object_bytes": len(payload), "object_sha256": sha(payload),
        **object_details(payload),
    }
    text = json.dumps(result, sort_keys=True, separators=(",", ":"), allow_nan=False)
    require(len(text) <= MAX_REPORT)
    return text
