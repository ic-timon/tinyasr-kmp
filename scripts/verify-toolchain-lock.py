#!/usr/bin/env python3
"""Check the generated wrapper pins and exact normalized wrapper bytes."""
import hashlib
import json
import re
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
lock = json.loads((ROOT / "toolchain.lock.json").read_text())
pin = lock["kotlin_toolchain"]

for name in ("kotlin", "kotlin.bat"):
    content = (ROOT / name).read_bytes().replace(b"\r\n", b"\n")
    text = content.decode()
    for key, expected in (
        ("kotlin_cli_version", pin["version"]),
        ("kotlin_cli_sha256", pin["sha256"]),
    ):
        found = re.findall(rf"^(?:set )?{key}=([A-Za-z0-9._+-]+)$", text, re.MULTILINE)
        if found != [expected]:
            raise SystemExit(f"{name}: {key} inconsistent with lock")
    if hashlib.sha256(content).hexdigest() != pin["wrapper_sha256_normalized_lf"][name]:
        raise SystemExit(f"{name}: wrapper digest mismatch")
    print(f"PASS: {name} pins and normalized SHA-256")
module = (ROOT / "tinyasr-kmp/module.yaml").read_text()
if not re.search(rf"^    version: {re.escape(lock['kotlin'])}$", module, re.MULTILINE):
    raise SystemExit("Kotlin compiler version mismatch in module.yaml")
if lock["sdk_license"] != "Apache-2.0" or "Apache License, Version 2.0" not in module:
    raise SystemExit("SDK license metadata mismatch")
rust = tomllib.loads((ROOT / "rust-toolchain.toml").read_text())
if rust["toolchain"]["channel"] != lock["rust_toolchain"]:
    raise SystemExit("Rust toolchain version mismatch")
print("PASS: Kotlin compiler, Rust and SDK license metadata pins")
