#!/usr/bin/env python3
"""Unsigned pre-publication fixture adapters; fail closed on foreign files."""
import argparse
import hashlib
import io
import os
import sys
import tempfile
import ctypes
import json
import re
import stat
import zipfile
from pathlib import Path, PurePosixPath
from patch_aar import ABIS, check_elf, zip_bytes, require
from verify_publication import GROUP, ALGORITHMS, unique_object, verify

VERSION = "0.0.1"
ANDROID = "g0-bridge-android"
WEB = "g0-web-assets"
NESTED = "libs/g0-bridge-jvm.jar"
MODULES = {
    "g0-bridge": "common",
    ANDROID: "android",
    "g0-bridge-jvm": "common",
    "g0-bridge-macosarm64": "macos-arm64",
    "g0-bridge-wasm-js": "common",
    "g0-desktop-runtime": "desktop-macos-arm64",
    WEB: "web",
}
WEB_ASSETS = {"g0worker/worker.js", "g0worker/g0stub.wasm"}
HASHES = (".md5", ".sha1", ".sha256", ".sha512")
SUFFIXES = {
    "g0-bridge": (".jar", "-kotlin-tooling-metadata.json"),
    ANDROID: (".aar", "-javadoc.jar"),
    "g0-bridge-jvm": (".jar", "-javadoc.jar"),
    "g0-bridge-macosarm64": (".klib", "-javadoc.jar", "-cinterop-g0stub.klib"),
    "g0-bridge-wasm-js": (".klib", "-javadoc.jar"),
    "g0-desktop-runtime": (".jar", "-javadoc.jar"),
    WEB: (".jar", "-javadoc.jar"),
}


def expected_names(module, version):
    return {artifact_stem(module, version) + suffix
            for suffix in (".module", ".pom", *SUFFIXES[module])}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def dump(data):
    return (json.dumps(data, sort_keys=True, indent=2) + "\n").encode()


def signed(name):
    upper = name.upper()
    return upper.endswith((".ASC", ".SIG", ".SF", ".RSA", ".DSA", ".EC")) or (
        upper.startswith("META-INF/SIG-")
    )


def safe_path(name):
    require(name and not name.startswith("/") and "\\" not in name and
            not any(ord(c) < 32 for c in name) and
            not re.match(r"^[A-Za-z]:", name) and
            all(p not in ("", ".", "..") for p in name.split("/")),
            f"unsafe path: {name!r}")


def read_zip(source):
    with zipfile.ZipFile(source) as archive:
        entries, seen = {}, set()
        for item in archive.infolist():
            require(item.orig_filename == item.filename, "ZIP filename truncation")
            name = item.filename.removesuffix("/")
            safe_path(name)
            require(item.file_size <= 16 * 1024 * 1024, "fixture ZIP member too large")
            require(name.casefold() not in seen, f"duplicate/ambiguous ZIP path: {name}")
            seen.add(name.casefold())
            require(not item.flag_bits & 1 and not signed(name), "encrypted or signed ZIP input")
            kind = stat.S_IFMT(item.external_attr >> 16)
            require(kind in (0, stat.S_IFDIR if item.is_dir() else stat.S_IFREG),
                    f"non-regular ZIP member: {name}")
            if not item.is_dir():
                entries[name] = archive.read(item)
        files_folded = {name.casefold() for name in entries}
        for name in entries:
            require(not any(str(p).casefold() in files_folded for p in PurePosixPath(name).parents),
                    "ZIP file/directory collision")
        manifest = entries.get("META-INF/MANIFEST.MF", b"").lower()
        require(b"-digest:" not in manifest and b"-digest-" not in manifest,
                "signed JAR manifest")
    return entries


def relocate(original, expected_aar_entries, expected_native, nested=NESTED):
    entries = read_zip(io.BytesIO(original))
    require(set(entries) == set(expected_aar_entries), "unexpected AAR entry set")
    require(nested in entries and "AndroidManifest.xml" in entries, "wrong target AAR")
    jar = read_zip(io.BytesIO(entries[nested]))
    paths = {p for p in jar if p.startswith("jni/") or p.endswith(".so")}
    require(paths == set(expected_native), "wrong native payload set")
    report = {}
    for path in sorted(paths):
        abi = path.split("/")[1]
        require(abi in ABIS, "unsupported fixture ABI")
        data = jar.pop(path)
        require(sha(data) == expected_native[path], f"native source digest mismatch: {path}")
        report[path] = {"sha256": sha(data), "size": len(data),
                        "p_align": check_elf(data, ABIS[abi])}
        entries[path] = data
    entries[nested] = zip_bytes(jar)
    return zip_bytes(entries), report


def artifact_stem(module, version=VERSION):
    return f"{module}-{version}"


def read_slice(repo, module, version):
    directory = repo / GROUP / module / version
    require(directory.is_dir() and not directory.is_symlink(), f"missing coordinate: {module}")
    stem = artifact_stem(module, version)
    allowed = expected_names(module, version)
    files = {}
    for path in directory.iterdir():
        require(path.is_file() and not path.is_symlink(), f"non-regular Maven member: {path.name}")
        if path.name == "_remote.repositories":
            continue  # MavenLocal bookkeeping, not publication payload
        require(not signed(path.name), "signed publication input")
        if path.suffix in HASHES:
            target = path.with_suffix("")
            require(target.name in allowed and target.is_file(), "orphan checksums")
            require(path.read_text().strip() == hashlib.new(path.suffix[1:], target.read_bytes()).hexdigest(),
                    "input checksum mismatch")
            continue  # all final checksums regenerated
        require(path.name in allowed, f"unexpected source artifact: {path.name}")
        files[path.name] = path.read_bytes()
    require(set(files) == allowed, "incomplete coordinate")
    return files


def stage(repo, output, role, version=VERSION):
    require(role in set(MODULES.values()), "unknown producer role")
    require(version == VERSION, "fixture version mismatch")
    require(not output.exists(), "stage already exists")
    verify(repo)
    selected = {}
    report = {}
    for module, owner in MODULES.items():
        if owner != role:
            continue
        files = read_slice(repo, module, version)
        if module == ANDROID:
            stem = artifact_stem(module, version)
            aar = stem + ".aar"
            old = files[aar]
            native = read_zip(io.BytesIO(read_zip(io.BytesIO(old))[NESTED]))
            # Source contract produced by the fixed stub plugin; all expected
            # ABI paths are explicit. Their digests are recorded in the slice
            # report; no cross-rebuild byte identity is inferred.
            expected = {f"jni/{abi}/libg0stub.so": sha(native[f"jni/{abi}/libg0stub.so"])
                        for abi in ABIS}
            files[aar], report["jni"] = relocate(
                old, {"AndroidManifest.xml", NESTED}, expected)
            model = json.loads(files[stem + ".module"], object_pairs_hook=unique_object)
            refs = 0
            for variant in model["variants"]:
                for record in variant.get("files", []):
                    require(record["url"] == aar, "unexpected Android variant payload")
                    require(record["size"] == len(old), "input metadata size mismatch")
                    for algorithm in ALGORITHMS:
                        if algorithm in record:
                            require(record[algorithm] == hashlib.new(algorithm, old).hexdigest(),
                                    "input metadata digest mismatch")
                    record["size"] = len(files[aar])
                    for algorithm in ALGORITHMS:
                        record[algorithm] = hashlib.new(algorithm, files[aar]).hexdigest()
                    refs += 1
            require(refs == 2, "expected two AAR references")
            require(next(iter(model)) == "formatVersion", "invalid metadata field order")
            # Gradle requires formatVersion as the first field.
            files[stem + ".module"] = (json.dumps(model, indent=2) + "\n").encode()
            report["aar"] = sha(files[aar])
        if module == WEB:
            assets = read_zip(io.BytesIO(files[artifact_stem(module, version) + ".jar"]))
            require({p for p in assets if p.startswith("g0worker/")} == WEB_ASSETS,
                    "unexpected Worker payload set")
            report["assets"] = {p: sha(assets[p]) for p in sorted(WEB_ASSETS)}
        for name, data in files.items():
            key = str(GROUP / module / version / name)
            selected[key] = data
    output.mkdir(parents=True)
    for name, data in selected.items():
        path = output / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    manifest = {"version": version, "role": role,
                "files": {name: sha(data) for name, data in sorted(selected.items())},
                "report": report}
    (output / "slice.json").write_bytes(dump(manifest))
    return manifest


def digest(value):
    return isinstance(value, str) and re.fullmatch(r"[0-9a-f]{64}", value) is not None


def exact_object(value, keys, label):
    require(isinstance(value, dict) and set(value) == set(keys), f"invalid {label} schema")


def digest_map(value, keys, label):
    exact_object(value, keys, label)
    require(all(digest(v) for v in value.values()), f"invalid {label} digest")


def load_slice_manifest(path, version):
    require(path.is_file() and not path.is_symlink(), "non-regular slice manifest")
    model = json.loads(path.read_bytes(), object_pairs_hook=unique_object)
    exact_object(model, {"version", "role", "files", "report"}, "slice manifest")
    role = model["role"]
    require(isinstance(role, str) and role in MODULES.values() and
            isinstance(model["version"], str) and model["version"] == version,
            "slice version/owner mismatch")
    expected = {str(GROUP / module / version / filename)
                for module, owner in MODULES.items() if owner == role
                for filename in expected_names(module, version)}
    digest_map(model["files"], expected, "slice file map")
    for name in model["files"]:
        safe_path(name)

    # Reports are emitted by stage, not an alternative source of authority.
    # Require their declared structure and digest syntax as well.
    report = model["report"]
    if role == "android":
        exact_object(report, {"aar", "jni"}, "Android slice report")
        aar = str(GROUP / ANDROID / version / f"{artifact_stem(ANDROID, version)}.aar")
        require(digest(report["aar"]) and report["aar"] == model["files"][aar],
                "invalid AAR report digest")
        exact_object(report["jni"], {f"jni/{abi}/libg0stub.so" for abi in ABIS},
                     "JNI report")
        for native in report["jni"].values():
            exact_object(native, {"sha256", "size", "p_align"}, "native report")
            require(digest(native["sha256"]) and type(native["size"]) is int and native["size"] > 0,
                    "invalid native report digest/size")
            alignments = native["p_align"]
            require(isinstance(alignments, list) and alignments and
                    all(type(a) is int and a >= 16384 and not a & (a - 1) for a in alignments),
                    "invalid native report alignments")
    elif role == "web":
        exact_object(report, {"assets"}, "Web slice report")
        digest_map(report["assets"], WEB_ASSETS, "Web asset report")
    else:
        exact_object(report, set(), "slice report")
    return model


def publish_directory(source, destination):
    """Atomic no-replace rename, including a destination created concurrently."""
    # os.rename on POSIX may replace an existing *empty* directory. Use the
    # exclusive variants instead. Unsupported filesystems/platforms fail
    # closed rather than fall back to a potentially destructive rename.
    if sys.platform == "darwin":
        libc = ctypes.CDLL(None, use_errno=True)
        rename = libc.renamex_np
        rename.argtypes = (ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint)
        rename.restype = ctypes.c_int
        result = rename(os.fsencode(source), os.fsencode(destination), 0x00000004)  # RENAME_EXCL
    elif sys.platform.startswith("linux"):
        libc = ctypes.CDLL(None, use_errno=True)
        rename = libc.renameat2
        rename.argtypes = (ctypes.c_int, ctypes.c_char_p, ctypes.c_int,
                           ctypes.c_char_p, ctypes.c_uint)
        rename.restype = ctypes.c_int
        result = rename(-100, os.fsencode(source), -100, os.fsencode(destination), 1)  # RENAME_NOREPLACE
    elif sys.platform == "win32":
        os.rename(source, destination)  # Windows fails if destination exists.
        return
    else:
        raise ValueError("unsupported exclusive directory rename platform")
    if result != 0:
        error = ctypes.get_errno()
        raise OSError(error, os.strerror(error), str(destination))


def merge(slices, output, version=VERSION):
    require(version == VERSION and not os.path.lexists(output), "wrong version or existing output")
    collected, roles = {}, set()
    for directory in slices:
        require(directory.is_dir() and not directory.is_symlink(), "non-regular slice directory")
        model = load_slice_manifest(directory / "slice.json", version)
        role = model["role"]
        require(role not in roles, f"duplicate producer role: {role}")
        roles.add(role)
        actual = {}
        for path in directory.rglob("*"):
            require(not path.is_symlink() and (path.is_file() or path.is_dir()), "non-regular slice member")
            if path.is_file() and path != directory / "slice.json":
                actual[str(path.relative_to(directory))] = path
        require(set(actual) == set(model["files"]), "slice file set mismatch")
        for name, expected_digest in model["files"].items():
            data = actual[name].read_bytes()
            require(sha(data) == expected_digest and name not in collected, "slice digest/collision")
            collected[name] = data
    require(roles == set(MODULES.values()), "missing authoritative producer roles")
    output.parent.mkdir(parents=True, exist_ok=True)
    # Only this invocation's temporary directory is cleaned on failure. The
    # requested path stays absent until all validation and checksums finish.
    with tempfile.TemporaryDirectory(prefix=f".{output.name}-", dir=output.parent) as scratch:
        staging = Path(scratch)
        for name, data in sorted(collected.items()):
            path = staging / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            for algorithm in ALGORITHMS:
                Path(str(path) + "." + algorithm).write_text(hashlib.new(algorithm, data).hexdigest() + "\n")
        verify(staging)
        for module in MODULES:
            read_slice(staging, module, version)
        files = {str(p.relative_to(staging)): sha(p.read_bytes()) for p in staging.rglob("*") if p.is_file()}
        (staging / "SHA256SUMS").write_text("".join(f"{digest}  {name}\n" for name, digest in sorted(files.items())))
        publish_directory(staging, output)


def extract_web(repo, version, expected_version, output):
    require(version == expected_version == VERSION and not output.exists(), "version mismatch/existing output")
    verify(repo)
    files = read_slice(repo, WEB, version)
    jar = files[artifact_stem(WEB, version) + ".jar"]
    entries = read_zip(io.BytesIO(jar))
    require({p for p in entries if p.startswith("g0worker/")} == WEB_ASSETS, "unexpected Web assets")
    output.mkdir(parents=True)
    for name in sorted(WEB_ASSETS):
        path = output / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(entries[name])
    (output / "web-assets.json").write_bytes(dump({
        "version": version, "coordinate": f"org.tinyasr.g0spike:{WEB}:{version}",
        "jar_sha256": sha(jar), "files": {name: sha(entries[name]) for name in sorted(WEB_ASSETS)}
    }))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    sub = cli.add_subparsers(dest="command", required=True)
    st = sub.add_parser("stage")
    st.add_argument("repo", type=Path); st.add_argument("output", type=Path); st.add_argument("role")
    me = sub.add_parser("merge")
    me.add_argument("output", type=Path); me.add_argument("slices", nargs="+", type=Path)
    we = sub.add_parser("web")
    we.add_argument("repo", type=Path); we.add_argument("version"); we.add_argument("expected_version")
    we.add_argument("output", type=Path)
    args = cli.parse_args()
    if args.command == "stage":
        print(json.dumps(stage(args.repo, args.output, args.role), indent=2))
    elif args.command == "merge":
        merge(args.slices, args.output)
    else:
        extract_web(args.repo, args.version, args.expected_version, args.output)


if __name__ == "__main__":
    main()
