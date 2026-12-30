#!/usr/bin/env python3
"""Real artifact/cache negative and clean-rebuild checks; no models or device."""
import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
import build as b

TASKS = {
    "macos-arm64": "nativeMacArm64",
    "android-arm64-v8a": "nativeAndroidArm64",
    "android-x86_64": "nativeAndroidX64",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-dir", required=True, type=Path)
    parser.add_argument("--second-toolchain", type=Path, help="independent byte-cloned Rust installation for cross-root rebuild proof")
    args = parser.parse_args()
    outputs = {target: args.build_dir.resolve()/"tasks"/f"_tinyasr-kmp_{task}@tinyasr-build"/"native" for target, task in TASKS.items()}
    builder = Path(__file__).with_name("build.py")

    def invoke(target, output, *, expect=None, verify=True, before=(), after=(), second=False):
        cmd = [sys.executable, str(builder), *map(str, before), "build", "--target", target, "--output", str(output), *map(str, after)]
        if verify: cmd.append("--verify-only")
        env = dict(os.environ)
        if second and args.second_toolchain: env["TINYASR_RUST_TOOLCHAIN_DIR"] = str(args.second_toolchain)
        r = subprocess.run(cmd, env=env, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        print(r.stdout.strip(), flush=True)
        if expect is None:
            b.require(r.returncode == 0, f"verification/build failed: {target}")
        else:
            b.require(r.returncode != 0 and expect in r.stdout, f"expected failure not observed: {expect}")

    with tempfile.TemporaryDirectory(prefix="native-check-", dir="/tmp") as scratch:
        w = Path(scratch)
        for target, output in outputs.items():
            invoke(target, output)
            duplicate = w/target
            invoke(target, duplicate, verify=False, second=True)
            old, new = b.load(output/"manifest.json"), b.load(duplicate/"manifest.json")
            b.require(old["input_key"] == new["input_key"], "clean rebuild key differs")
            b.require(old["files"]["libtinyasr.a"] == new["files"]["libtinyasr.a"], "clean archive bytes differ")
            print(f"PASS clean rebuild {target}: {old['files']['libtinyasr.a']['sha256']}", flush=True)
        arm = outputs["android-arm64-v8a"]
        x64 = outputs["android-x86_64"]
        invoke("android-x86_64", arm, expect="stale or wrong-target native output")
        corrupt = w/"corrupt"; shutil.copytree(arm, corrupt)
        with (corrupt/"libtinyasr.a").open("r+b") as f: f.write(b"BAD!")
        invoke("android-arm64-v8a", corrupt, expect="damaged native output")
        forged = w/"wrong-machine"; shutil.copytree(arm, forged)
        shutil.copyfile(x64/"libtinyasr.a", forged/"libtinyasr.a")
        manifest = b.load(forged/"manifest.json")
        manifest["files"]["libtinyasr.a"] = b.identity(forged/"libtinyasr.a")
        (forged/"manifest.json").write_bytes(b.encoded(manifest))
        invoke("android-arm64-v8a", forged, expect="archive digest differs from trusted")
        # Architecture parser remains a separate independent check.
        try:
            b.archive_arch(forged/"libtinyasr.a", "android-arm64-v8a")
            raise AssertionError("wrong ELF object accepted")
        except ValueError as error:
            b.require("wrong ELF archive member" in str(error), "unexpected archive parser failure")
        dup = w/"duplicate-manifest"; shutil.copytree(arm, dup)
        path = dup/"manifest.json"; path.write_text('{"input_key":"bad",'+path.read_text()[1:])
        invoke("android-arm64-v8a", dup, expect="duplicate JSON key")
        # Genuine same-machine, exact-39-symbol inert object with a
        # self-authored manifest (including corrected digest/count). It
        # would return ABI10 if executed. A scratch marker proves no probe
        # executed the forged code before trusted digest rejection.
        fake = w/"same-target-stub"; shutil.copytree(outputs["macos-arm64"], fake)
        marker = w/"forged-probe-executed"
        c = w/"fake.c"; obj = w/"fake.o"
        c.write_text("#include <stdio.h>\nunsigned tinyasr_version(void) { FILE *f=fopen(" + json.dumps(str(marker)) + ", \"w\"); if(f) fclose(f); return 10; }\n" + "\n".join(f"int {name}(void) {{ return 0; }}" for name in sorted(b.EXPORTS - {"tinyasr_version"})))
        clang = b.run(["xcrun", "--sdk", "macosx", "--find", "clang"], capture=True)
        ar = b.run(["xcrun", "--find", "ar"], capture=True)
        nm = b.run(["xcrun", "--find", "nm"], capture=True)
        sdk = b.run(["xcrun", "--sdk", "macosx", "--show-sdk-path"], capture=True)
        b.run([clang, "-arch", "arm64", "-isysroot", sdk, "-c", c, "-o", obj])
        (fake/"libtinyasr.a").unlink()  # only our scratch copy
        b.run([ar, "rcs", fake/"libtinyasr.a", obj])
        manifest = b.load(fake/"manifest.json")
        (fake/"tinyasr.def").write_text(b.definition(fake.resolve()))
        manifest["members"] = b.archive_arch(fake/"libtinyasr.a", "macos-arm64")
        manifest["exports"] = b.exported(fake/"libtinyasr.a", "macos-arm64", nm)
        manifest["files"]["libtinyasr.a"] = b.identity(fake/"libtinyasr.a")
        manifest["files"]["tinyasr.def"] = b.identity(fake/"tinyasr.def")
        (fake/"manifest.json").write_bytes(b.encoded(manifest))
        invoke("macos-arm64", fake, expect="archive digest differs from trusted")
        b.require(not marker.exists(), "forged ABI probe was executed")
        print("PASS inert same-target 39-symbol archive with rehashed manifest rejected before execution", flush=True)
        changed = w/"changed-toolchain.lock.json"; lock = b.load(b.ROOT/"toolchain.lock.json")
        lock["scope"] += " (synthetic cache-invalidation test)"; changed.write_bytes(b.encoded(lock))
        invoke("android-arm64-v8a", arm, expect="unattested input key", before=("--toolchain-lock",changed))
        changed_output = w/"changed-key"
        invoke("android-arm64-v8a", changed_output, verify=False, before=("--toolchain-lock",changed))
        original, changed_manifest = b.load(arm/"manifest.json"), b.load(changed_output/"manifest.json")
        b.require(original["input_key"] != changed_manifest["input_key"], "changed input did not invalidate cache")
        b.require(original["files"]["libtinyasr.a"] == changed_manifest["files"]["libtinyasr.a"], "non-build-affecting lock change altered archive")
        invoke("android-arm64-v8a", changed_output, expect="unattested input key", before=("--toolchain-lock",changed))
        invoke("android-arm64-v8a", changed_output, verify=False, before=("--toolchain-lock",changed))
        # A self-authored manifest cannot authenticate unknown-key archive
        # either: normal build must recompile, compare, and reject.
        unknown_forged = w/"unknown-forged"; shutil.copytree(changed_output, unknown_forged)
        shutil.copyfile(x64/"libtinyasr.a", unknown_forged/"libtinyasr.a")
        manifest = b.load(unknown_forged/"manifest.json")
        manifest["files"]["libtinyasr.a"] = b.identity(unknown_forged/"libtinyasr.a")
        (unknown_forged/"manifest.json").write_bytes(b.encoded(manifest))
        invoke("android-arm64-v8a", unknown_forged, verify=False, expect="archive digest differs from trusted", before=("--toolchain-lock",changed))
        # Exercise a known-key fresh build against a deliberately wrong
        # trusted record in an isolated copy of the repository builder.
        # The actual reviewed attestation file remains read-only.
        test_root = w/"bad-attestation-repo"; (test_root/"native-build").mkdir(parents=True)
        test_builder = test_root/"native-build/build.py"; shutil.copyfile(builder, test_builder)
        record = b.load(b.ROOT/"native-build/archive-attestations.json")
        record["archives"][original["input_key"]]["archive"]["sha256"] = "0"*64
        (test_root/"native-build/archive-attestations.json").write_bytes(b.encoded(record))
        bad_destination = w/"bad-attestation-output"
        result = subprocess.run([sys.executable, str(test_builder), "--upstream-lock", str(b.ROOT/"upstream.lock"), "--toolchain-lock", str(b.ROOT/"toolchain.lock.json"), "--rust-toolchain", str(b.ROOT/"rust-toolchain.toml"), "build", "--source", str(b.ROOT/".native-input/source"), "--target", "android-arm64-v8a", "--output", str(bad_destination)], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        print(result.stdout.strip(), flush=True)
        b.require(result.returncode != 0 and "archive digest differs from trusted" in result.stdout and not bad_destination.exists(), "known-key fresh build accepted a wrong expected digest")
        wrong_abi = w/"wrong-abi.lock"; lock = b.load(b.ROOT/"upstream.lock"); lock["source"]["c_api_version"] = 11; wrong_abi.write_bytes(b.encoded(lock))
        no_output = w/"no-output"
        invoke("android-arm64-v8a", no_output, verify=False, expect="unsupported pinned C ABI", before=("--upstream-lock",wrong_abi))
        b.require(not no_output.exists(), "wrong ABI produced output")
        broken_source = w/"broken-source"; shutil.copytree(b.ROOT/".native-input/source", broken_source)
        path = broken_source/"src/lib.rs"; path.write_bytes(path.read_bytes()+b"\n")
        invoke("android-arm64-v8a", no_output, verify=False, expect="pinned source bytes mismatch", after=("--source",broken_source))
        b.require(not no_output.exists(), "wrong source produced output")
        # Ensure neither the failed checks nor fresh builds changed originals.
        for target, output in outputs.items(): invoke(target, output)
    print("PASS actual cache, rebuild, target, input, ABI, damage and fail-closed checks")


if __name__ == "__main__":
    main()
