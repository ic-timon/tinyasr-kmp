#!/usr/bin/env python3
"""Link the thin JNI bridge against attested G2-01 static output; no packaging."""
import argparse
import os
import subprocess
import sys
import tempfile
from pathlib import Path
import build as b

ROOT = Path(__file__).resolve().parents[1]
NAMES = {"Java_io_github_ictimon_tinyasr_internal_jni_JniBindings_" + name for name in (
    "version", "openModel", "modelLangCount", "modelLang", "modelChunkMs", "openLid",
    "createSessionWithContext", "push", "fileNext", "finish", "detect", "closeHandle",
)}


def jni_symbols(nm, target, path):
    mac = b.TARGETS[target][1] == "mach"
    args = [nm, "--no-llvm-bc", "-gU", path] if mac else [nm, "--no-llvm-bc", "-D", "--defined-only", "--extern-only", path]
    symbols = set()
    for line in b.run(args, capture=True).splitlines():
        fields = line.split()
        if len(fields) >= 3 and fields[-2].upper() in {"T", "W"}:
            name = fields[-1].removeprefix("_") if mac else fields[-1]
            symbols.add(name)
    return symbols


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--target", choices=b.TARGETS, required=True)
    p.add_argument("--archive-dir", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--test-hooks", action="store_true", help="Mac only, explicitly isolated test JNI symbols")
    args = p.parse_args()
    try:
        output = args.output.absolute()
        b.require(not output.exists() and not output.is_symlink(), "JNI output destination already exists")
        mac = b.TARGETS[args.target][1] == "mach"
        b.require(not args.test_hooks or mac, "test hooks restricted to host Mac")
        # This is the actual reviewed attestation verification path, not a
        # writable manifest-only check. No unknown-key shared link allowed.
        b.run([sys.executable, ROOT/"native-build/build.py", "build", "--target", args.target,
               "--output", args.archive_dir, "--verify-only"])
        archive = args.archive_dir/"libtinyasr.a"
        manifest = b.load(args.archive_dir/"manifest.json")
        toolchain = b.load(ROOT/"toolchain.lock.json")
        _, _, _, _, clang, nm, sdk = b.tool_identity(toolchain, args.target)
        names = NAMES | ({"Java_io_github_ictimon_tinyasr_internal_jni_JniTestBindings_ownedFixture", "Java_io_github_ictimon_tinyasr_internal_jni_JniTestBindings_handleCount", "Java_io_github_ictimon_tinyasr_internal_jni_JniTestBindings_holdHandle"} if args.test_hooks else set())
        output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="jni-link-", dir=output.parent) as td:
            w = Path(td)
            temp = w/output.name
            flags = ["-std=c11", "-O2", "-Wall", "-Wextra", "-Werror", "-fPIC", "-fvisibility=hidden", "-I", args.archive_dir/"include"]
            if args.test_hooks: flags.append("-DTINYASR_JNI_TEST_HOOKS")
            src = ROOT/"native-build/jni/bridge.c"
            if mac:
                java = Path(os.environ["JAVA_HOME"])
                b.require((java/"include/jni.h").is_file() and (java/"include/darwin/jni_md.h").is_file(), "missing pinned JDK JNI headers")
                # Existing lock specifies Temurin JDK 21.0.12 for the Mac host.
                java_version = subprocess.check_output([str(java/"bin/java"), "-version"], stderr=subprocess.STDOUT, text=True)
                b.require('"21.0.12"' in java_version and 'Temurin' in java_version, "JDK JNI header pin mismatch")
                exports = w/"exports.txt"; exports.write_text("\n".join("_"+name for name in sorted(names))+"\n")
                b.run([clang, *flags, "-arch", "arm64", "-isysroot", sdk, "-I", java/"include", "-I", java/"include/darwin", "-dynamiclib", src,
                       "-Xlinker", "-force_load", "-Xlinker", archive, "-framework", "Security", "-framework", "CoreFoundation",
                       "-install_name", "@rpath/libtinyasr-jni.dylib", "-Wl,-S",
                       "-Xlinker", "-exported_symbols_list", "-Xlinker", exports, "-o", temp])
                b.require(b.run(["xcrun", "lipo", "-archs", temp], capture=True) == "arm64", "wrong JNI dylib architecture")
            else:
                exports = w/"exports.map"; exports.write_text("{ global: "+"; ".join(sorted(names))+"; local: *; };\n")
                b.run([clang, *flags, "-shared", src, "-Wl,--no-undefined", "-Wl,--whole-archive", archive,
                       "-Wl,--no-whole-archive", "-Wl,-z,max-page-size=16384", "-Wl,-z,common-page-size=16384",
                       "-Wl,-soname,libtinyasr-jni.so", "-Wl,-s",
                       "-Xlinker", "--version-script", "-Xlinker", exports, "-ldl", "-llog", "-lm", "-o", temp])
                print("PT_LOAD alignments:", b.elf_alignment(temp, args.target))
                dynamic = b.run([Path(nm).with_name("llvm-readelf"), "-d", temp], capture=True)
                needed = [line.split("[", 1)[1].split("]", 1)[0] for line in dynamic.splitlines() if "(NEEDED)" in line]
                soname = [line.split("[", 1)[1].split("]", 1)[0] for line in dynamic.splitlines() if "(SONAME)" in line]
                b.require(len(needed) == len(set(needed)) and set(needed) == {"libdl.so", "liblog.so", "libm.so", "libc.so"}
                          and soname == ["libtinyasr-jni.so"] and "(RPATH)" not in dynamic and "(RUNPATH)" not in dynamic,
                          f"unexpected Android JNI dependency closure: {needed}, {soname}")
            actual = jni_symbols(nm, args.target, temp)
            b.require(actual == names, f"JNI exported-symbol mismatch: missing {sorted(names-actual)}, extra {sorted(actual-names)}")
            sha = b.digest(temp)
            b.rename_exclusive(temp, output)
        print(f"JNI link-only {args.target} archive_key={manifest['input_key']} sha256={sha} exports={len(names)} test_hooks={args.test_hooks}")
        return 0
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError) as exc:
        print(f"JNI link FAIL: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
