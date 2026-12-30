"""Bounded BSD ar/Mach-O diagnostic fingerprints; never extract or execute."""
import base64
import hashlib
import json
import re
import struct

MAX_BYTES = 64 * 1024 * 1024
MAX_MEMBERS = 512
MAX_INDEX_BYTES = 16 * 1024 * 1024
MAX_INDEX_ENTRIES = 65536
MAX_NAME_BYTES = 512
MAX_LOAD_COMMANDS = 128
# Probe detail is separately capped at 4 KiB; together details <=32 KiB.
MAX_REPORT = 28 * 1024
GROUP_SIZE = 32
FIELDS = ("size", "name", "ar_header", "payload", "metadata")
OBJECT_NAME = re.compile(rb"[A-Za-z0-9_.+\-]+")
INDEX_NAMES = {b"__.SYMDEF", b"__.SYMDEF SORTED"}
OWN_OBJECT = re.compile(rb"tinyasr-[0-9a-f]{16}\.tinyasr\.[0-9a-f]{16}-cgu\.0\.rcgu\.o")


def require(ok):
    if not ok:
        raise ValueError("unsupported or invalid native archive structure")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def fingerprint(value):
    return sha((json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False) + "\n").encode())


def number(field, base=10):
    digits = field.strip(b" ")
    require(bool(digits) and re.fullmatch(rb"[0-7]+" if base == 8 else rb"[0-9]+", digits) is not None)
    return int(digits, base)


def index_metadata(payload):
    # Current Mac producer uses BSD32 ranlib even for ARM64 objects.
    # Unknown index formats fail closed rather than guessing offsets.
    require(8 <= len(payload) <= MAX_INDEX_BYTES)
    table_bytes = struct.unpack_from("<I", payload, 0)[0]
    require(table_bytes % 8 == 0 and 0 < table_bytes // 8 <= MAX_INDEX_ENTRIES
            and 8 + table_bytes <= len(payload))
    string_bytes = struct.unpack_from("<I", payload, 4 + table_bytes)[0]
    string_start = 8 + table_bytes
    string_end = string_start + string_bytes
    require(0 < string_bytes and string_end <= len(payload))
    strings = payload[string_start:string_end]
    # Ending NUL means every nonempty suffix beginning at a valid offset
    # has a terminator, with no quadratic search through a large table.
    require(strings[-1] == 0)
    padding = payload[string_end:]
    require(len(padding) <= 7 and not any(padding))
    offsets = set()
    for str_offset, member_offset in struct.iter_unpack("<II", payload[4:4 + table_bytes]):
        require(str_offset < string_bytes and strings[str_offset] != 0)
        offsets.add(member_offset)
    info = {"format": "bsd32", "entries": table_bytes // 8,
            "string_table_bytes": string_bytes, "padding_bytes": len(padding),
            "ranlib_table_sha256": sha(payload[4:4 + table_bytes]),
            "string_table_sha256": sha(strings)}
    return info, offsets


def object_metadata(payload):
    # Validate essential 64-bit Mach-O object header and exact bounded load
    # command layout. This is not a complete Mach-O/relocation verifier.
    require(len(payload) >= 32)
    magic, cpu, _, filetype, count, size, _, _ = struct.unpack_from("<8I", payload)
    require(magic == 0xfeedfacf and cpu == 0x0100000c and filetype == 1
            and 0 < count <= MAX_LOAD_COMMANDS and size % 8 == 0
            and 32 + size <= len(payload))
    end = 32 + size
    cursor = 32
    for _ in range(count):
        require(cursor + 8 <= end)
        command, cmdsize = struct.unpack_from("<II", payload, cursor)
        require(command != 0 and cmdsize >= 8 and cmdsize % 8 == 0 and cursor + cmdsize <= end)
        cursor += cmdsize
    require(cursor == end)
    return sha(payload[:end])


def parse(data, expected_objects, own_matches=None):
    require(8 < len(data) <= MAX_BYTES and data[:8] == b"!<arch>\n")
    require(type(expected_objects) is int and 0 < expected_objects < MAX_MEMBERS)
    view = memoryview(data)
    position = 8
    members = []
    index_info = None
    index_offsets = set()
    object_offsets = set()
    while position < len(data):
        require(len(members) < MAX_MEMBERS and position + 60 <= len(data))
        header = bytes(view[position:position + 60])
        require(header[-2:] == b"`\n")
        # BSD ar fixed-width metadata: timestamp, uid, gid, octal mode, size.
        for field in (header[16:28], header[28:34], header[34:40]):
            number(field)
        number(header[40:48], base=8)
        size = number(header[48:58])
        start = position + 60
        end = start + size
        next_position = end + size % 2
        require(size > 0 and next_position <= len(data))
        padding = bytes(view[end:next_position])
        require(padding in (b"", b"\n"))
        field = header[:16].rstrip(b" ")
        name_bytes = b""
        if field.startswith(b"#1/"):
            length = number(field[3:])
            require(0 < length <= MAX_NAME_BYTES and length < size)
            name_bytes = bytes(view[start:start + length])
            name = name_bytes.rstrip(b"\0")
            require(b"\0" not in name)
            start += length
        else:
            # Traditional short object names may have one terminating slash.
            # GNU symbol/string table formats are intentionally unsupported.
            name = field.removesuffix(b"/")
        require(0 < len(name) <= MAX_NAME_BYTES)
        payload = view[start:end]
        if name in INDEX_NAMES:
            require(not members and index_info is None)
            index_info, index_offsets = index_metadata(payload)
            metadata = fingerprint(index_info)
        else:
            require(index_info is not None and name not in (b".", b"..")
                    and OBJECT_NAME.fullmatch(name) is not None)
            object_offsets.add(position)
            metadata = object_metadata(payload)
            if own_matches is not None and OWN_OBJECT.fullmatch(name):
                own_matches.append((len(members), sha(name), payload))
        members.append({"size": len(payload), "name": sha(name),
                        "ar_header": sha(header + name_bytes + padding),
                        "payload": sha(payload), "metadata": metadata})
        position = next_position
    require(position == len(data) and index_info is not None and len(object_offsets) == expected_objects
            and index_offsets.issubset(object_offsets))
    return members, index_info


def group_digests(members):
    return {f: fingerprint([m[f] for m in members]) for f in FIELDS}


def member_tag(member):
    # Four ordered 64-bit prefixes packed into a single base64url string
    # for compact localization only. Full SHA256 group/aggregate digests
    # retain the decisive comparison.
    packed = b"".join(bytes.fromhex(member[field])[:8] for field in FIELDS[1:])
    return base64.urlsafe_b64encode(packed).decode().rstrip("=")


def structure_report(data, expected_objects, candidate, input_key, own_matches=None):
    require(type(data) in (bytes, bytearray) and 0 < len(data) <= MAX_BYTES
            and type(candidate) is dict and set(candidate) == {"size", "sha256"}
            and type(candidate["size"]) is int and candidate["size"] == len(data)
            and type(candidate["sha256"]) is str and candidate["sha256"] == sha(data)
            and type(input_key) is str and re.fullmatch(r"[0-9a-f]{64}", input_key) is not None)
    members, index_info = parse(data, expected_objects, own_matches)
    report = {
        "kind": "UNTRUSTED_ARCHIVE_STRUCTURE_ONLY",
        "candidate_input_key": input_key,
        "candidate_archive_bytes_not_attested": candidate,
        "format": "bsd32-arm64-macho-objects",
        "member_count_including_index": len(members),
        "object_count": expected_objects,
        "index": index_info | {"payload_sha256": members[0]["payload"],
                               "ar_header_sha256": members[0]["ar_header"]},
        "aggregate_sha256": group_digests(members),
        "group_size": GROUP_SIZE,
        "groups": [
            {"first_index": i, "count": len(group), "payload_bytes": sum(m["size"] for m in group),
             "sha256": group_digests(group)}
            for i in range(0, len(members), GROUP_SIZE)
            for group in [members[i:i + GROUP_SIZE]]
        ],
        "member_tag_encoding": "base64url-no-padding of four SHA256-first-8-byte tags: name,ar_header,payload,metadata; diagnostic only",
        "member_columns": ["payload_size", "packed_name_ar_header_payload_metadata_tag"],
        "member_tags_by_index": [[m["size"], member_tag(m)] for m in members],
    }
    def encode():
        return json.dumps(report, sort_keys=True, separators=(",", ":"), allow_nan=False)
    line = encode()
    if len(line) > MAX_REPORT:
        report["member_tags_by_index"] = None
        report["member_tags_status"] = "OMITTED_REPORT_BOUND"
        line = encode()
    require(len(line) <= MAX_REPORT)
    return line
