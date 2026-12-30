#!/usr/bin/env python3
"""Pinned native C ABI static archives; offline build, no models/publishing.

The Amper plugin invokes this action. Source preparation is an explicit
read-only copy from the pinned sparse checkout; user chooses its location.
Only macOS arm64 host and G2 target slices are currently supported.
"""
import argparse
import hashlib
import json
import os
import platform
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TARGETS = {
    "macos-arm64": ("aarch64-apple-darwin", "mach", 0x0100000C),
    "android-arm64-v8a": ("aarch64-linux-android", "elf", 183),
    "android-x86_64": ("x86_64-linux-android", "elf", 62),
}
ABI = 10
ANDROID_API = 23
CARGO_ARGS = ["build", "--offline", "--locked", "--release", "--features", "c-api"]
RUST_FLAGS = [
    "--remap-path-prefix={source}=/tinyasr-source",
    "--remap-path-prefix={work}=/tinyasr-build",
    # Rust std source locations referenced by this crate's own CGU contain
    # the installed sysroot path unless explicitly remapped. Preserve the
    # same ordered flag template even when lexical and canonical roots match.
    "--remap-path-prefix={rust_lexical}=/tinyasr-toolchain",
    "--remap-path-prefix={rust_dir}=/tinyasr-toolchain",
]
# Exact native C API v10 exports in both pinned headers; the two
# tinylid allocation helpers are explicitly wasm32-only upstream.
EXPORTS = set("""
tinyasr_chunk_ms tinyasr_file_finish tinyasr_file_free tinyasr_file_lang tinyasr_file_new tinyasr_file_next tinyasr_file_position tinyasr_file_progress tinyasr_file_push tinyasr_file_set_context tinyasr_free tinyasr_lang tinyasr_lang_count tinyasr_load tinyasr_load_file tinyasr_session_finish tinyasr_session_free tinyasr_session_lang tinyasr_session_new tinyasr_session_push tinyasr_session_set_context tinyasr_set_para tinyasr_set_para_file tinyasr_set_parallel_for tinyasr_set_threads tinyasr_version tinylid_detect tinylid_free tinylid_language tinylid_load tinylid_log_mel tinylid_num_languages tinylid_predict tinylid_predict_parallel tinylid_restrict tinylid_set_parallel_for tinylid_set_threads tinylid_set_vad tinylid_speech
""".split())


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(path):
    require(path.is_file(), f"missing file: {path}")
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def identity(path):
    return {"size": path.stat().st_size, "sha256": digest(path)}


def unique_object(pairs):
    obj = {}
    for k, v in pairs:
        require(k not in obj, f"duplicate JSON key: {k}")
        obj[k] = v
    return obj


def load(path):
    return json.loads(path.read_text(), object_pairs_hook=unique_object)


def encoded(obj):
    return (json.dumps(obj, sort_keys=True, separators=(",", ":")) + "\n").encode()


def key(obj):
    return hashlib.sha256(encoded(obj)).hexdigest()


def run(args, *, cwd=None, env=None, capture=False):
    result = subprocess.run([str(x) for x in args], cwd=cwd, env=env, check=True,
                            text=True, stdout=subprocess.PIPE if capture else None)
    return result.stdout.strip() if capture else None


def exact_files(root):
    require(root.is_dir() and not root.is_symlink(), f"not a real input/output directory: {root}")
    files = set()
    for p in root.rglob("*"):
        require(not p.is_symlink(), f"symlink forbidden in native artifact: {p}")
        if p.is_file():
            files.add(p.relative_to(root).as_posix())
        else:
            require(p.is_dir(), f"nonregular native file: {p}")
    return files


def source_manifest(lock):
    source = lock["source"]
    require(lock["schema_version"] == 1 and source["c_api_version"] == ABI, "unsupported pinned C ABI")
    require(source["cargo_resolution"]["external_packages"] == [], "external Cargo dependencies require review")
    require(source["cargo_resolution"]["root"]["packages"] == [{"name": "tinyasr", "version": source["cargo_version"], "dependency_names": []}], "unexpected Cargo graph")
    native = {p: v for p, v in source["source_files"].items()
              if p in {"Cargo.toml", "LICENSE", "README.md"} or p.startswith(("src/", "include/"))}
    require({"Cargo.toml", "LICENSE", "README.md", "include/tinyasr.h", "include/tinylid.h", "src/lib.rs"} <= native.keys(), "missing native source files")
    for p in native:
        require(not Path(p).is_absolute() and ".." not in Path(p).parts, "illegal native source path")
    native["Cargo.lock"] = source["cargo_resolution"]["root"]["generated_lock"]
    return native


def verify_source(root, lock):
    wanted = source_manifest(lock)
    require(exact_files(root) == set(wanted), "native source file set mismatch")
    for p, expected in wanted.items():
        require(identity(root / p) == expected, f"pinned source bytes mismatch: {p}")
    return wanted


def prepare(source, output, lock, rust_dir):
    pinned = lock["source"]
    git = lambda *a: run(["git", "-C", source, *a], capture=True)
    require(git("rev-parse", "HEAD") == pinned["commit"] and git("rev-parse", "HEAD^{tree}") == pinned["tree"], "wrong source commit/tree")
    if output.exists() or output.is_symlink():
        verify_source(output, lock)
        print(f"Verified existing source: {output}")
        return
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="native-source-", dir=output.parent) as t:
        stage = Path(t) / "source"
        stage.mkdir()
        for p, expected in source_manifest(lock).items():
            dest = stage / p
            dest.parent.mkdir(parents=True, exist_ok=True)
            original = source / p
            if p == "Cargo.lock" and not original.exists():
                continue
            require(not original.is_symlink() and original.is_file(), f"invalid source path: {p}")
            # Verify the copy itself, not only the original before copying.
            shutil.copyfile(original, dest)
            require(identity(dest) == expected, f"wrong source bytes: {p}")
        if not (stage / "Cargo.lock").exists():
            with tempfile.TemporaryDirectory(prefix="native-lock-", dir="/tmp") as tmp:
                work = Path(tmp).resolve()
                copied = work / "source"
                shutil.copytree(stage, copied)
                reject_ambient_cargo_config(copied)
                env = build_env(rust_dir, work, [])
                run([rust_dir / "bin/cargo", "generate-lockfile", "--offline"], cwd=copied, env=env)
                shutil.copyfile(copied / "Cargo.lock", stage / "Cargo.lock")
        verify_source(stage, lock)
        rename_exclusive(stage, output)
    print(f"Prepared native source {pinned['commit']} (no models): {output}")


def rename_exclusive(source, dest):
    # Mac host is the only validated executable producer. No replacement
    # under a racing target name, even if that target happens to be empty.
    import ctypes
    libc = ctypes.CDLL(None, use_errno=True)
    rename = libc.renamex_np
    rename.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint]
    rename.restype = ctypes.c_int
    if rename(os.fsencode(source), os.fsencode(dest), 0x00000004) != 0:  # RENAME_EXCL
        raise OSError(ctypes.get_errno(), f"exclusive install failed: {dest}")


def rust_toolchain(toolchain):
    override = os.environ.get("TINYASR_RUST_TOOLCHAIN_DIR")
    lexical = Path(override).absolute() if override else Path(run(["rustup", "which", "--toolchain", toolchain["rust_toolchain"], "rustc"], capture=True)).absolute().parent.parent
    rust_dir = lexical.resolve()
    rustc, cargo = rust_dir / "bin/rustc", rust_dir / "bin/cargo"
    rust_version = run([rustc, "-Vv"], capture=True)
    cargo_version = run([cargo, "-V"], capture=True)
    require(rust_version.startswith("rustc " + toolchain["host_validated"]["rust"][:-1] + " "), "Rust pin mismatch")
    require(cargo_version.startswith("cargo " + toolchain["host_validated"]["cargo"][:-1] + " "), "Cargo pin mismatch")
    require(run([rustc, "--print", "sysroot"], capture=True) == str(rust_dir), "Rust sysroot mismatch")
    return rust_dir, lexical, rust_version, cargo_version


def tree_identity(root):
    require(root.is_dir(), f"missing toolchain component directory: {root}")
    return {p.relative_to(root).as_posix(): identity(p) for p in sorted(root.rglob("*")) if p.is_file()}


def tool_identity(toolchain, target):
    triple, kind, _ = TARGETS[target]
    rust_dir, rust_lexical, rustver, cargover = rust_toolchain(toolchain)
    libs = rust_dir / "lib/rustlib" / triple / "lib"
    require(any(libs.glob("libstd-*.rlib")), f"missing pinned Rust target {triple}; provision explicitly")
    core = {"rustc": rustver, "cargo": cargover,
            "rust_binaries": {p: identity(rust_dir / p) for p in ("bin/rustc", "bin/cargo")},
            "rust_compiler_libraries": {p.name: identity(p) for p in sorted((rust_dir / "lib").glob("*.dylib"))},
            "rust_target_libraries": tree_identity(libs)}
    if kind == "mach":
        xcode = run(["xcodebuild", "-version"], capture=True)
        require(xcode.splitlines()[0] == "Xcode " + toolchain["host_validated"]["xcode"].split(" (")[0] and xcode.splitlines()[1] == "Build version " + toolchain["host_validated"]["xcode"].split(" (")[1].rstrip(")"), "Xcode pin mismatch")
        clang = Path(run(["xcrun", "--sdk", "macosx", "--find", "clang"], capture=True))
        nm = Path(run(["xcrun", "--find", "nm"], capture=True))
        ld = Path(run(["xcrun", "--find", "ld"], capture=True))
        sdk = Path(run(["xcrun", "--sdk", "macosx", "--show-sdk-path"], capture=True))
        version = run([clang, "--version"], capture=True)
        require(version.startswith(toolchain["host_validated"]["clang"].replace("clang ", "clang version ") + " "), "Apple Clang pin mismatch")
        resource = Path(run([clang, "--print-resource-dir"], capture=True))
        probe_core = {
            "xcode": xcode, "clang": version.splitlines()[0],
            "tools": {p.name: identity(p) for p in (clang, nm, ld)},
            "sdk_settings": identity(sdk / "SDKSettings.json"),
            "link_deps": {
                "libLTO.dylib": identity(clang.parent.parent / "lib/libLTO.dylib"),
                "clang_runtime": identity(Path(run([clang, "--print-libgcc-file-name"], capture=True))),
                "libSystem.tbd": identity(sdk / "usr/lib/libSystem.tbd"),
                "Security.tbd": identity(sdk / "System/Library/Frameworks/Security.framework/Versions/A/Security.tbd"),
                "CoreFoundation.tbd": identity(sdk / "System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation.tbd"),
            },
            "probe_headers": {
                "clang_stdint": identity(resource / "include/stdint.h"),
                "clang_stddef": identity(resource / "include/stddef.h"),
                "sdk_stdint": identity(sdk / "usr/include/stdint.h"),
                "sdk_types": identity(sdk / "usr/include/sys/_types.h"),
            },
        }
    else:
        ndk = Path(os.environ.get("ANDROID_NDK_HOME", "")).resolve()
        require(os.environ.get("ANDROID_NDK_HOME"), "ANDROID_NDK_HOME required")
        props = ndk / "source.properties"
        require(re.search(r"^Pkg.Revision\s*=\s*" + re.escape(toolchain["host_validated"]["ndk"]) + r"\s*$", props.read_text(), re.M), "NDK pin mismatch")
        llvm = ndk / "toolchains/llvm/prebuilt/darwin-x86_64"
        clang = llvm / "bin" / f"{triple}{ANDROID_API}-clang"
        nm = llvm / "bin/llvm-nm"
        sdk = llvm / "sysroot"
        probe_core = {
            "ndk": identity(props), "clang": run([clang, "--version"], capture=True).splitlines()[0],
            "tools": {p: identity(llvm / "bin" / p) for p in (clang.name, "clang", "ld.lld", "llvm-nm")},
            "api_libraries": tree_identity(sdk / "usr/lib" / triple / str(ANDROID_API)),
            "link_deps": {
                "clang_builtins": identity(Path(run([clang, "--print-libgcc-file-name"], capture=True))),
                "libunwind.a": identity(Path(run([clang, "--print-file-name=libunwind.a"], capture=True))),
            },
        }
    # Rust archive identity is separate from the freshly executed link probe.
    # Probe fingerprints are a useful but explicitly non-exhaustive snapshot
    # of the installed SDK/NDK linker closure, not a full sysroot attestation.
    return core, probe_core, rust_dir, rust_lexical, clang, nm, sdk


def build_env(rust_dir, work, flags):
    # Isolate Cargo and ignore host Cargo config/wrappers/flags and target
    # overrides. Only required host tool discovery variables are inherited.
    env = {k: os.environ[k] for k in ("DEVELOPER_DIR",) if k in os.environ}
    env["HOME"] = str(work / "home")
    (work / "home").mkdir(exist_ok=True)
    env["PATH"] = "/usr/bin:/bin:/usr/sbin:/sbin"
    env["TMPDIR"] = str(work)
    env.update(CARGO_HOME=str(work / "cargo-home"), CARGO_TARGET_DIR=str(work / "target"),
               RUSTC=str(rust_dir / "bin/rustc"), CARGO_INCREMENTAL="0", CARGO_NET_OFFLINE="true",
               CARGO_ENCODED_RUSTFLAGS="\x1f".join(flags), SOURCE_DATE_EPOCH="0", LC_ALL="C")
    return env


def reject_ambient_cargo_config(source):
    # Cargo also searches .cargo/config{,.toml} in working-directory ancestors.
    # Refuse unexpected files (including dangling symlinks) without reading
    # them; isolated CARGO_HOME alone does not suppress ancestor config.
    for ancestor in (source, *source.parents):
        for name in ("config", "config.toml"):
            config = ancestor / ".cargo" / name
            require(not config.exists() and not config.is_symlink(), f"ambient Cargo config forbidden: {config}")


def archive_attestations(path):
    doc = load(path)
    require(set(doc) == {"schema", "archives"} and type(doc["schema"]) is int and doc["schema"] == 1 and isinstance(doc["archives"], dict), "invalid archive attestation schema")
    for input_key, record in doc["archives"].items():
        require(re.fullmatch(r"[0-9a-f]{64}", input_key) is not None, "invalid attestation input key")
        require(isinstance(record, dict) and set(record) == {"target", "archive"} and record["target"] in TARGETS, "invalid archive attestation record")
        archive = record["archive"]
        require(isinstance(archive, dict) and set(archive) == {"size", "sha256"} and type(archive["size"]) is int and archive["size"] > 0 and isinstance(archive["sha256"], str) and re.fullmatch(r"[0-9a-f]{64}", archive["sha256"]) is not None, "invalid attested archive identity")
    return doc["archives"]


def expected_archive(inputs, attestations):
    record = attestations.get(key(inputs))
    if record is None: return None
    require(record["target"] == inputs["target"], "attestation target mismatch")
    return record["archive"]


def require_archive_identity(path, expected):
    require(identity(path) == expected, "archive digest differs from trusted expected/rebuilt archive")


def archive_arch(path, target):
    _, kind, machine = TARGETS[target]
    data = path.read_bytes()
    require(data[:8] == b"!<arch>\n", "invalid or thin archive")
    i, objects = 8, 0
    while i < len(data):
        require(i + 60 <= len(data) and data[i+58:i+60] == b"`\n", "invalid archive member header")
        header = data[i:i+60]
        rawname = header[:16].decode("ascii").strip()
        size = int(header[48:58].decode("ascii").strip())
        start, end = i + 60, i + 60 + size
        require(size >= 0 and end <= len(data), "truncated archive member")
        name = rawname
        if rawname.startswith("#1/"):
            n = int(rawname[3:]); require(0 < n <= size, "invalid archive extended name")
            name = data[start:start+n].rstrip(b"\0").decode("utf-8"); start += n
        if name not in {"/", "//", "/SYM64/"} and not name.startswith("__.SYMDEF"):
            b = data[start:end]
            if kind == "mach":
                require(len(b) >= 32 and b[:4] == b"\xcf\xfa\xed\xfe" and struct.unpack_from("<I", b, 4)[0] == machine and struct.unpack_from("<I", b, 12)[0] == 1, f"wrong Mach-O archive member: {name}")
            else:
                require(len(b) >= 64 and b[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<HH", b, 16) == (1, machine), f"wrong ELF archive member: {name}")
            objects += 1
        i = end + size % 2
    require(i == len(data) and objects > 0, "truncated or empty archive")
    return objects


def exported(path, target, nm):
    args = [nm, "--no-llvm-bc", "-gU", path] if TARGETS[target][1] == "mach" else [nm, "--no-llvm-bc", "--defined-only", "--extern-only", path]
    text = run(args, capture=True)
    names = set()
    for line in text.splitlines():
        fields = line.split()
        if len(fields) >= 3 and fields[-2].upper() in {"T", "W"}:
            name = fields[-1].removeprefix("_") if TARGETS[target][1] == "mach" else fields[-1]
            if name.startswith(("tinyasr_", "tinylid_")):
                names.add(name)
    require(names == EXPORTS, f"C ABI export mismatch: missing {sorted(EXPORTS-names)}, extra {sorted(names-EXPORTS)}")
    return sorted(names)


def elf_alignment(path, target):
    b = path.read_bytes()
    require(b[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<HH", b, 16) == (3, TARGETS[target][2]), "wrong shared probe ELF identity")
    phoff = struct.unpack_from("<Q", b, 32)[0]
    phsize, phnum = struct.unpack_from("<HH", b, 54)
    require(phsize == 56 and phoff + phsize * phnum <= len(b), "invalid ELF program headers")
    align = []
    for i in range(phnum):
        offset = phoff + i * phsize
        if struct.unpack_from("<I", b, offset)[0] != 1: continue
        file_offset, vaddr = struct.unpack_from("<QQ", b, offset+8)
        alignment = struct.unpack_from("<Q", b, offset+48)[0]
        require(alignment >= 16384 and alignment & (alignment-1) == 0 and file_offset % alignment == vaddr % alignment, "shared probe fails 16 KiB PT_LOAD alignment")
        align.append(alignment)
    require(align, "no PT_LOAD segments")
    return align


def build_key(args, lock, toolchain, core):
    return {"schema": 2, "target": args.target, "rust_target": TARGETS[args.target][0], "abi": ABI,
            "source_commit": lock["source"]["commit"], "source_tree": lock["source"]["tree"],
            "source_files": source_manifest(lock), "upstream_lock": identity(args.upstream_lock),
            "toolchain_lock": identity(args.toolchain_lock), "rust_toolchain": identity(args.rust_toolchain),
            "builder": identity(Path(__file__)), "cargo_flags": CARGO_ARGS, "rust_flags": RUST_FLAGS,
            "native_build_environment": {"CARGO_INCREMENTAL": "0", "CARGO_NET_OFFLINE": "true", "SOURCE_DATE_EPOCH": "0", "PATH": "/usr/bin:/bin:/usr/sbin:/sbin", "HOME": "isolated"},
            "android_api": ANDROID_API if TARGETS[args.target][1] == "elf" else None,
            "link_flags": ["-Wl,-z,max-page-size=16384", "-Wl,-z,common-page-size=16384"] if TARGETS[args.target][1] == "elf" else ["Security", "CoreFoundation"],
            "tool_identity": core}


def definition(output):
    # K/N .def quoted paths, reject characters with ambiguous syntax.
    p = str(output)
    require(not any(c in p for c in ('"', '\n', '\r', '\\')), "unsafe cinterop output path")
    return f'headers = tinyasr.h tinylid.h\nheaderFilter = tinyasr.h tinylid.h\npackage = tinyasr.internal.capi\ncompilerOpts = -I"{p}/include"\nstaticLibraries = libtinyasr.a\nlibraryPaths = "{p}"\nlinkerOpts = -framework Security -framework CoreFoundation\n'


def verify_output(output, inputs, target, nm, trusted_archive, probe_core, final_path=None):
    actual_files = exact_files(output)
    manifest_path = output / "manifest.json"
    manifest = load(manifest_path)
    require(set(manifest) == {"input_key", "inputs", "files", "members", "exports", "link_probe", "probe_identity"}, "invalid native manifest schema")
    require(encoded(manifest["inputs"]) == encoded(inputs) and manifest["input_key"] == key(inputs), "stale or wrong-target native output; use fresh build directory")
    files = {"libtinyasr.a", "include/tinyasr.h", "include/tinylid.h", "LICENSE"}
    if TARGETS[target][1] == "mach": files.add("tinyasr.def")
    require(actual_files == files | {"manifest.json"} and set(manifest["files"]) == files, "native output file set mismatch")
    for f in files:
        require(identity(output/f) == manifest["files"][f], f"damaged native output: {f}")
    # The adjacent output manifest is writable metadata, not provenance.
    # Demand trusted archive bytes before passing them to nm or a linker.
    require_archive_identity(output / "libtinyasr.a", trusted_archive)
    require(encoded(manifest["probe_identity"]) == encoded(probe_core), "stale link probe tool identity; use fresh build directory")
    require(type(manifest["members"]) is int and manifest["members"] == archive_arch(output/"libtinyasr.a", target), "archive member count mismatch")
    require(manifest["exports"] == exported(output/"libtinyasr.a", target, nm), "export manifest mismatch")
    for f in ("include/tinyasr.h", "include/tinylid.h", "LICENSE"):
        require(manifest["files"][f] == inputs["source_files"][f], f"wrong locked output: {f}")
    if TARGETS[target][1] == "mach":
        require((output/"tinyasr.def").read_text() == definition(final_path or output), "invalid cinterop definition")
        require(manifest["link_probe"] == {"abi_runtime": ABI}, "invalid host ABI probe")
    else:
        probe = manifest["link_probe"]
        require(set(probe) == {"pt_load_alignments", "abi_runtime"} and probe["abi_runtime"] is None and probe["pt_load_alignments"] and all(type(x) is int and x >= 16384 and x & (x-1) == 0 for x in probe["pt_load_alignments"]), "invalid Android link probe")
    return manifest


def link_probe(archive, target, clang, nm, sdk, stage, work, env):
    if TARGETS[target][1] == "mach":
        probe = work / "abi.c"
        probe.write_text('#include "tinyasr.h"\nint main(void) { return tinyasr_version() == 10 ? 0 : 1; }\n')
        exe = work / "abi"
        run([clang, "-arch", "arm64", "-isysroot", sdk, "-I", stage/"include", probe, "-Xlinker", "-force_load", "-Xlinker", archive, "-framework", "Security", "-framework", "CoreFoundation", "-o", exe], env=env)
        run([exe], env=env)
        linked = {"abi_runtime": ABI}
    else:
        probe = work / "abi-link-only.so"
        run([clang, "-shared", "-Wl,--no-undefined", "-Wl,--whole-archive", archive, "-Wl,--no-whole-archive", "-Wl,-z,max-page-size=16384", "-Wl,-z,common-page-size=16384", "-ldl", "-llog", "-lm", "-o", probe], env=env)
        linked = {"abi_runtime": None, "pt_load_alignments": elf_alignment(probe, target)}
        exported(probe, target, nm)
    return linked


def compile_archive(args, lock, rust_dir, rust_lexical, clang, sdk, work):
    source = work / "source"
    shutil.copytree(args.source, source)
    verify_source(source, lock)
    reject_ambient_cargo_config(source)
    triple, kind, _ = TARGETS[args.target]
    flags = [f.format(source=source, work=work, rust_dir=rust_dir, rust_lexical=rust_lexical) for f in RUST_FLAGS]
    env = build_env(rust_dir, work, flags)
    env[f"CARGO_TARGET_{triple.upper().replace('-', '_')}_LINKER"] = str(clang)
    if kind == "mach": env["SDKROOT"] = str(sdk)
    cargo = rust_dir / "bin/cargo"
    metadata = json.loads(run([cargo, "metadata", "--offline", "--locked", "--format-version", "1"], cwd=source, env=env, capture=True))
    require(len(metadata["packages"]) == 1 and metadata["packages"][0]["source"] is None and metadata["packages"][0]["dependencies"] == [], "unexpected actual Cargo dependency graph")
    run([cargo, *CARGO_ARGS, "--target", triple], cwd=source, env=env)
    archive = work/"target"/triple/"release/libtinyasr.a"
    # Do not let locally installed sysroot or build directory leak in the
    # archive. Test literal lexical and physical paths, not just the remap flags.
    payload = archive.read_bytes()
    for p in {str(rust_lexical), str(rust_dir), str(work), str(source)}:
        require(os.fsencode(p) not in payload, "private build/toolchain path embedded in archive")
    return archive, source, env


def build(args, lock, toolchain):
    require(platform.system() == "Darwin" and platform.machine() == "arm64", "unvalidated native build host")
    verify_source(args.source, lock)
    core, probe_core, rust_dir, rust_lexical, clang, nm, sdk = tool_identity(toolchain, args.target)
    inputs = build_key(args, lock, toolchain, core)
    trusted = expected_archive(inputs, archive_attestations(ROOT / "native-build/archive-attestations.json"))
    requested = args.output.absolute()
    require(not requested.is_symlink(), "native output may not be a symlink")
    output = requested.parent.resolve() / requested.name
    if output.exists() or output.is_symlink():
        # Unknown-key outputs cannot promote their own writable metadata into
        # trusted digest evidence. Normal build independently rebuilds; strict
        # verify-only requires the committed expected identity.
        require(trusted is not None or not args.verify_only, "unattested input key; verify-only requires committed archive digest")
        with tempfile.TemporaryDirectory(prefix="native-verify-", dir="/tmp") as temp:
            work = Path(temp).resolve()
            if trusted is None:
                rebuilt, _, _ = compile_archive(args, lock, rust_dir, rust_lexical, clang, sdk, work)
                trusted = identity(rebuilt)
            manifest = verify_output(output, inputs, args.target, nm, trusted, probe_core)
            linked = link_probe(output / "libtinyasr.a", args.target, clang, nm, sdk, output, work, build_env(rust_dir, work, []))
            require(linked == manifest["link_probe"], "cached native link/ABI probe mismatch")
        print(f"Native cache hit (verified) {args.target}: {key(inputs)}")
        return
    require(not args.verify_only, "native output absent")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="native-build-", dir="/tmp") as temp, tempfile.TemporaryDirectory(prefix="native-install-", dir=output.parent) as install:
        work = Path(temp).resolve()
        original, source, env = compile_archive(args, lock, rust_dir, rust_lexical, clang, sdk, work)
        stage = Path(install) / "output"; stage.mkdir(); (stage/"include").mkdir()
        archive = stage / "libtinyasr.a"
        shutil.copyfile(original, archive)
        # Known key must match independently recorded digest BEFORE any link
        # or execution. Unknown fresh build derives trust from this isolated
        # compilation, not from neighboring manifest (never self-attests).
        if trusted is None: trusted = identity(original)
        require_archive_identity(archive, trusted)
        for f in ("include/tinyasr.h", "include/tinylid.h", "LICENSE"):
            shutil.copyfile(source/f, stage/f)
        members = archive_arch(archive, args.target)
        exports = exported(archive, args.target, nm)
        linked = link_probe(archive, args.target, clang, nm, sdk, stage, work, env)
        if TARGETS[args.target][1] == "mach":
            (stage/"tinyasr.def").write_text(definition(output))
        manifest = {"input_key": key(inputs), "inputs": inputs, "files": {p: identity(stage/p) for p in sorted(exact_files(stage))}, "members": members, "exports": exports, "link_probe": linked, "probe_identity": probe_core}
        (stage/"manifest.json").write_bytes(encoded(manifest))
        verify_output(stage, inputs, args.target, nm, trusted, probe_core, final_path=output)
        rename_exclusive(stage, output)
    verify_output(output, inputs, args.target, nm, trusted, probe_core)
    print(f"Native built {args.target}: key={key(inputs)} lib={digest(output/'libtinyasr.a')} members={members} exports={len(exports)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream-lock", type=Path, default=ROOT/"upstream.lock")
    parser.add_argument("--toolchain-lock", type=Path, default=ROOT/"toolchain.lock.json")
    parser.add_argument("--rust-toolchain", type=Path, default=ROOT/"rust-toolchain.toml")
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("prepare"); p.add_argument("--source", type=Path, required=True); p.add_argument("--output", type=Path, default=ROOT/".native-input/source")
    p = sub.add_parser("build"); p.add_argument("--source", type=Path, default=ROOT/".native-input/source"); p.add_argument("--target", choices=TARGETS, required=True); p.add_argument("--output", type=Path, required=True); p.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()
    try:
        lock, toolchain = load(args.upstream_lock), load(args.toolchain_lock)
        require(platform.system() == "Darwin" and platform.machine() == "arm64", "unvalidated native build host")
        require(tomllib.loads(args.rust_toolchain.read_text()).get("toolchain") == {"channel": toolchain["rust_toolchain"], "profile": "minimal"}, "rust-toolchain.toml pin mismatch")
        require(platform.python_version() == toolchain["host_validated"]["python"], "Python pin mismatch")
        if args.command == "prepare": prepare(args.source, args.output, lock, rust_toolchain(toolchain)[0])
        else: build(args, lock, toolchain)
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError) as exc:
        print(f"Native build FAIL: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
