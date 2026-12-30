"""Read-only, bounded Mac archive failure diagnostics; never trust or link it."""
import hashlib
import json
import os
import re
import stat
import struct
from pathlib import Path

import archive_structure
import macho_own_object

MAX_MANIFEST = 128 * 1024
MAX_ARCHIVE = 64 * 1024 * 1024
MAX_REPORT = 32 * 1024
MAX_LIBRARY_ENTRIES = 128
HEX64 = re.compile(r"[0-9a-f]{64}")
HEX40 = re.compile(r"[0-9a-f]{40}")
LIBRARY = re.compile(r"lib[A-Za-z0-9_.+-]{1,120}\.(?:dylib|rlib|rmeta|a)")
MANIFEST_FIELDS = {"input_key", "inputs", "files", "members", "exports", "link_probe", "probe_identity"}
INPUT_FIELDS = {"schema", "target", "rust_target", "abi", "source_commit", "source_tree",
                "source_files", "upstream_lock", "toolchain_lock", "rust_toolchain", "builder",
                "cargo_flags", "rust_flags", "native_build_environment", "android_api",
                "link_flags", "tool_identity"}
RUST_FIELDS = {"rustc", "cargo", "rust_binaries", "rust_compiler_libraries", "rust_target_libraries"}
PROBE_FIELDS = {"xcode", "clang", "tools", "sdk_settings", "link_deps", "probe_headers"}
FILE_FIELDS = {"libtinyasr.a", "include/tinyasr.h", "include/tinylid.h", "LICENSE", "tinyasr.def"}
CARGO_FLAGS = ["build", "--offline", "--locked", "--release", "--features", "c-api"]
RUST_FLAGS = ["--remap-path-prefix={source}=/tinyasr-source",
              "--remap-path-prefix={work}=/tinyasr-build",
              "--remap-path-prefix={rust_lexical}=/tinyasr-toolchain",
              "--remap-path-prefix={rust_dir}=/tinyasr-toolchain"]
BUILD_ENV = {"CARGO_INCREMENTAL": "0", "CARGO_NET_OFFLINE": "true", "SOURCE_DATE_EPOCH": "0",
             "PATH": "/usr/bin:/bin:/usr/sbin:/sbin", "HOME": "isolated"}


def require(ok):
    if not ok:
        raise ValueError("invalid archive diagnostic input")


def keys(value, expected):
    require(type(value) is dict and set(value) == expected)


def hex_digest(value, pattern=HEX64):
    require(type(value) is str and pattern.fullmatch(value) is not None)


def identity(value):
    keys(value, {"size", "sha256"})
    require(type(value["size"]) is int and 0 < value["size"] <= 2**31)
    hex_digest(value["sha256"])


def identities(value, expected=None):
    if expected is not None:
        keys(value, expected)
    else:
        require(type(value) is dict and 0 < len(value) <= MAX_LIBRARY_ENTRIES)
        for name in value:
            require(LIBRARY.fullmatch(name) is not None)
    for entry in value.values():
        identity(entry)


def version_text(value):
    # Never publish raw version strings. Restrict expected diagnostic shapes
    # to bounded ASCII version text, not arbitrary paths or control data.
    require(type(value) is str and 0 < len(value) <= 512
            and re.fullmatch(r"[A-Za-z0-9 :()._+\-\n]+", value) is not None)


def canonical(value):
    # Same input-key encoding as the pinned native builder (including LF).
    return (json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False) + "\n").encode()


def fingerprint(value):
    return hashlib.sha256(canonical(value)).hexdigest()


def unique_object(pairs):
    value = {}
    for key, item in pairs:
        require(key not in value)
        value[key] = item
    return value


def reject_number(_):
    raise ValueError("invalid archive diagnostic input")


def source_paths(upstream):
    return {"Cargo.lock"} | {name for name in upstream["source"]["source_files"]
                            if name in {"Cargo.toml", "LICENSE", "README.md"}
                            or name.startswith(("src/", "include/"))}


def validate_manifest(manifest, upstream):
    keys(manifest, MANIFEST_FIELDS)
    hex_digest(manifest["input_key"])
    inputs = manifest["inputs"]
    keys(inputs, INPUT_FIELDS)
    require(type(inputs["schema"]) is int and inputs["schema"] == 2
            and type(inputs["abi"]) is int and inputs["abi"] == 10
            and inputs["target"] == "macos-arm64" and inputs["rust_target"] == "aarch64-apple-darwin"
            and inputs["android_api"] is None)
    for name in ("source_commit", "source_tree"):
        hex_digest(inputs[name], HEX40)
    for name in ("builder", "toolchain_lock", "upstream_lock", "rust_toolchain"):
        identity(inputs[name])
    identities(inputs["source_files"], source_paths(upstream))
    require(inputs["cargo_flags"] == CARGO_FLAGS and inputs["rust_flags"] == RUST_FLAGS
            and inputs["link_flags"] == ["Security", "CoreFoundation"]
            and inputs["native_build_environment"] == BUILD_ENV)
    rust = inputs["tool_identity"]
    keys(rust, RUST_FIELDS)
    for name in ("rustc", "cargo"):
        version_text(rust[name])
    identities(rust["rust_binaries"], {"bin/rustc", "bin/cargo"})
    for name in ("rust_compiler_libraries", "rust_target_libraries"):
        identities(rust[name])
    probe = manifest["probe_identity"]
    keys(probe, PROBE_FIELDS)
    for name in ("xcode", "clang"):
        version_text(probe[name])
    identities(probe["tools"], {"clang", "nm", "ld"})
    identity(probe["sdk_settings"])
    identities(probe["link_deps"], {"libLTO.dylib", "clang_runtime", "libSystem.tbd",
                                    "Security.tbd", "CoreFoundation.tbd"})
    identities(probe["probe_headers"], {"clang_stdint", "clang_stddef", "sdk_stdint", "sdk_types"})
    identities(manifest["files"], FILE_FIELDS)
    require(type(manifest["members"]) is int and 0 < manifest["members"] <= 10000)
    exports = manifest["exports"]
    require(type(exports) is list and 0 < len(exports) <= 128)
    require(all(type(name) is str and re.fullmatch(r"(?:tinyasr|tinylid)_[a-z0-9_]{1,80}", name)
                for name in exports) and exports == sorted(set(exports)))
    keys(manifest["link_probe"], {"abi_runtime"})
    require(type(manifest["link_probe"]["abi_runtime"]) is int and manifest["link_probe"]["abi_runtime"] == 10)
    require(fingerprint(inputs) == manifest["input_key"])


def open_regular(work, relative, limit):
    # The job's work root is trusted/exclusive. Never follow a symlink in
    # the fixed output subtree; never open a device, FIFO or oversized file.
    require(work.is_dir() and not work.is_symlink()
            and not relative.is_absolute() and ".." not in relative.parts)
    path = work
    for part in relative.parts[:-1]:
        path /= part
        require(stat.S_ISDIR(path.lstat().st_mode))
    path /= relative.name
    require(stat.S_ISREG(path.lstat().st_mode))
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    try:
        info = os.fstat(fd)
        require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= limit)
        return os.fdopen(fd, "rb"), info.st_size
    except BaseException:
        os.close(fd)
        raise


def read_candidate(work, native_dir, upstream, *, collect_bytes=False):
    directory = Path("producer-build") / native_dir
    stream, manifest_size = open_regular(work, directory / "manifest.json", MAX_MANIFEST)
    with stream:
        data = stream.read(MAX_MANIFEST + 1)
        require(len(data) == manifest_size)
    manifest = json.loads(data.decode("utf-8"), object_pairs_hook=unique_object,
                          parse_constant=reject_number, parse_float=reject_number)
    validate_manifest(manifest, upstream)
    stream, size = open_regular(work, directory / "libtinyasr.a", MAX_ARCHIVE)
    with stream:
        digest = hashlib.sha256()
        collected = bytearray() if collect_bytes else None
        remaining = size
        while remaining:
            chunk = stream.read(min(remaining, 1024 * 1024))
            require(bool(chunk))
            digest.update(chunk)
            if collected is not None:
                collected.extend(chunk)
            remaining -= len(chunk)
        require(not stream.read(1))
    candidate = {"size": size, "sha256": digest.hexdigest()}
    require(candidate == manifest["files"]["libtinyasr.a"])
    return manifest, candidate, collected


def input_report(manifest, candidate):
    inputs = manifest["inputs"]
    rust = inputs["tool_identity"]
    # Fixed allowlisted field names only. Hash library names too; no path,
    # flags, environment, version strings or raw manifest/archive bytes.
    report = {
        "kind": "UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY",
        "candidate_input_key": manifest["input_key"],
        "candidate_manifest_key_matches_recomputed": True,
        "input_component_sha256": {name: fingerprint(inputs[name]) for name in INPUT_FIELDS},
        "rust_component_sha256": {name: fingerprint(rust[name]) for name in RUST_FIELDS},
        "rust_file_identities_by_name_sha256": {
            group: {fingerprint(name): entry for name, entry in rust[group].items()}
            for group in ("rust_binaries", "rust_compiler_libraries", "rust_target_libraries")
        },
        "probe_component_sha256_not_archive_key": {
            name: fingerprint(manifest["probe_identity"][name]) for name in PROBE_FIELDS
        },
        "candidate_archive_bytes_not_attested": candidate,
        "claimed_member_count": manifest["members"],
        "claimed_export_count": len(manifest["exports"]),
    }
    # A canonical bounded log line; no partial output on invalid input.
    line = canonical(report).decode("ascii").rstrip("\n")
    require(len(line) <= MAX_REPORT)
    return line


def inspect(work, native_dir, upstream):
    manifest, candidate, _ = read_candidate(work, native_dir, upstream)
    return input_report(manifest, candidate)


def inspect_failure(work, native_dir, upstream, *, own_detail=False):
    # Separate backward-compatible diagnostics; only fixed allowlisted probe
    # file labels and byte identities. No raw path, version or environment.
    manifest, candidate, data = read_candidate(work, native_dir, upstream, collect_bytes=True)
    original = input_report(manifest, candidate)
    probe = manifest["probe_identity"]
    probe_report = canonical({
        "kind": "UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY",
        "candidate_input_key": manifest["input_key"],
        "tools": probe["tools"],
        "link_deps": probe["link_deps"],
    }).decode("ascii").rstrip("\n")
    require(len(probe_report) <= 4096)
    matches = [] if own_detail else None
    try:
        structure = archive_structure.structure_report(data, manifest["members"], candidate,
                                                     manifest["input_key"], matches)
    except (ValueError, TypeError, OverflowError, IndexError, RecursionError, struct.error):
        structure = None
    if own_detail:
        own = None
        if structure is not None:
            try:
                own = macho_own_object.report(matches, manifest["input_key"])
            except (ValueError, TypeError, OverflowError, IndexError, RecursionError, struct.error):
                pass
        return original, probe_report, structure, own
    return original, probe_report, structure
