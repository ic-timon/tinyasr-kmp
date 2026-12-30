#!/usr/bin/env python3
"""Real artifact/cache negative and clean-rebuild checks; no models or device."""
import argparse
import json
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
    args = parser.parse_args()
    outputs = {target: args.build_dir.resolve()/"tasks"/f"_tinyasr-kmp_{task}@tinyasr-build"/"native" for target, task in TASKS.items()}
    builder = Path(__file__).with_name("build.py")

    def invoke(target, output, *, expect=None, verify=True, before=(), after=()):
        cmd = [sys.executable, str(builder), *map(str, before), "build", "--target", target, "--output", str(output), *map(str, after)]
        if verify: cmd.append("--verify-only")
        r = subprocess.run(cmd, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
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
            invoke(target, duplicate, verify=False)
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
        invoke("android-arm64-v8a", forged, expect="wrong ELF archive member")
        dup = w/"duplicate-manifest"; shutil.copytree(arm, dup)
        path = dup/"manifest.json"; path.write_text('{"input_key":"bad",'+path.read_text()[1:])
        invoke("android-arm64-v8a", dup, expect="duplicate JSON key")
        changed = w/"changed-toolchain.lock.json"; lock = b.load(b.ROOT/"toolchain.lock.json")
        lock["scope"] += " (synthetic cache-invalidation test)"; changed.write_bytes(b.encoded(lock))
        invoke("android-arm64-v8a", arm, expect="stale or wrong-target native output", before=("--toolchain-lock",changed))
        changed_output = w/"changed-key"
        invoke("android-arm64-v8a", changed_output, verify=False, before=("--toolchain-lock",changed))
        original, changed_manifest = b.load(arm/"manifest.json"), b.load(changed_output/"manifest.json")
        b.require(original["input_key"] != changed_manifest["input_key"], "changed input did not invalidate cache")
        b.require(original["files"]["libtinyasr.a"] == changed_manifest["files"]["libtinyasr.a"], "non-build-affecting lock change altered archive")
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
