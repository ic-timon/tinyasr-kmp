#!/usr/bin/env python3
"""Generate the exact JVM runtime resource tree from the attested JNI link."""
import argparse
import subprocess
import sys
import tempfile
from pathlib import Path
import build as b

ROOT = Path(__file__).resolve().parents[1]
PREFIX = Path("tinyasr/runtime/macos-arm64")
LIBRARY = "libtinyasr-jni.dylib"


def build(archive_dir, output):
    output = output.absolute()
    b.require(not output.is_symlink(), "resource destination cannot be symlink")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="jvm-package-", dir=output.parent) as td:
        staged = Path(td) / "resources"
        runtime = staged / PREFIX
        runtime.mkdir(parents=True)
        library = runtime / LIBRARY
        b.run([sys.executable, ROOT / "native-build/jni-link.py", "--target", "macos-arm64",
               "--archive-dir", archive_dir, "--output", library])
        # The link is production-only, exact export set checked by jni-link.
        # No host/user paths or non-system shared-library dependencies.
        ids = b.run(["xcrun", "otool", "-D", library], capture=True).splitlines()[1:]
        b.require(ids == ["@rpath/" + LIBRARY], "unexpected dylib install name")
        dependencies = b.run(["xcrun", "otool", "-L", library], capture=True).splitlines()[1:]
        actual = [s.strip().split(" (compatibility version", 1)[0] for s in dependencies]
        expected = {"@rpath/" + LIBRARY, "/usr/lib/libSystem.B.dylib",
                    "/System/Library/Frameworks/Security.framework/Versions/A/Security",
                    "/System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation"}
        b.require(len(actual) == len(set(actual)) and set(actual) == expected,
                  f"unexpected dylib dependencies: {actual}")
        # Validate the linker-generated arm64 ad-hoc signature. This is a
        # local Mach-O integrity check, not a publisher identity/signing gate.
        b.run(["/usr/bin/codesign", "--verify", "--strict", library])
        archive = b.load(archive_dir / "manifest.json")
        manifest = ("format=1\nplatform=macos-arm64\nabi=10\n"
                    f"size={library.stat().st_size}\nsha256={b.digest(library)}\n"
                    f"archiveKey={archive['input_key']}\narchiveSha256={b.digest(archive_dir / 'libtinyasr.a')}\n")
        (runtime / "manifest.txt").write_text(manifest, encoding="ascii")
        if output.exists():
            b.require(output.is_dir() and not any(p.is_symlink() for p in output.rglob("*")), "unsafe existing resource tree")
            old = {p.relative_to(output) for p in output.rglob("*")}
            new = {p.relative_to(staged) for p in staged.rglob("*")}
            b.require(old == new and all((output/p).is_file() and b.digest(output/p) == b.digest(staged/p)
                       for p in new if (staged/p).is_file()), "stale/damaged JVM resources; use a fresh build directory")
        else:
            b.rename_exclusive(staged, output)
        print("JVM packaged runtime:", manifest.replace("\n", " "))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--archive-dir", required=True, type=Path)
    p.add_argument("--output", required=True, type=Path)
    args = p.parse_args()
    try:
        build(args.archive_dir, args.output)
        return 0
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError) as exc:
        print(f"JVM package FAIL: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
