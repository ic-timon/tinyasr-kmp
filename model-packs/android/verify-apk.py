#!/usr/bin/env python3
"""Verify the actual merged APK carries precisely the selected gzip assets."""
import argparse
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "model-packs/jvm"))
from packs import OPTIONAL_PINS, pinned, hash_stream


def verify(core, apk, paragraph=False, consumer_symbol=b"Lspike/models/UsageKt;"):
    subprocess.run([sys.executable, str(ROOT / "spikes/g2-05-android-consumer/verify-apk.py"),
                    str(core), str(apk)], check=True)
    selected = ("common", "latin", "mandarin") + (("paragraph",) if paragraph else ())
    expected = {f"assets/tinyasr-models/{name}/{file}.pack": pinned(file)[0]
                for name in selected for file in OPTIONAL_PINS[name][2]}
    licenses = {
        f"assets/tinyasr-model-licenses/{name}/{filename}"
        for name in selected for filename in (
            "LICENSE-SDK.txt", "LICENSE-models.txt", "NOTICE.md",
            *(("silero-vad-MIT.txt", "whisper-MIT.txt") if name == "common" else ()),
        )
    }
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("duplicate APK member")
        actual = {name for name in names if name.startswith("assets/tinyasr-models/") and not name.endswith("/")}
        if actual != expected.keys():
            raise ValueError("unexpected model APK asset set")
        actual_licenses = {name for name in names if name.startswith("assets/tinyasr-model-licenses/") and not name.endswith("/")}
        if actual_licenses != licenses:
            raise ValueError("unexpected model APK license sidecars")
        sidecars = {
            "LICENSE-SDK.txt": ROOT / "LICENSE",
            "LICENSE-models.txt": ROOT / "docs/third-party/licenses/tinyasr-models-Apache-2.0.txt",
            "NOTICE.md": ROOT / "docs/third-party/NOTICE.md",
            "silero-vad-MIT.txt": ROOT / "docs/third-party/licenses/silero-vad-MIT.txt",
            "whisper-MIT.txt": ROOT / "docs/third-party/licenses/whisper-MIT.txt",
        }
        for name in licenses:
            expected_bytes = sidecars[name.rsplit("/", 1)[1]].read_bytes()
            if archive.getinfo(name).file_size != len(expected_bytes) or archive.read(name) != expected_bytes:
                raise ValueError("APK license sidecar differs")
        for name, pin in sorted(expected.items()):
            with archive.open(name) as stream:
                actual = hash_stream(stream, pin["size"])
            if actual != {key: pin[key] for key in ("size", "sha256")}:
                raise ValueError("APK asset pin differs")
            print(name, actual)
        dex = [archive.read(name) for name in names if name.endswith(".dex")]
        for symbol in (b"Lio/github/ictimon/tinyasr/packs/AndroidModelPacks;", b"Lio/github/ictimon/tinyasr/packs/LatinPackKt;",
                       b"Lio/github/ictimon/tinyasr/packs/MandarinPackKt;", b"Lio/github/ictimon/tinyasr/packs/CommonPackKt;",
                       b"Lio/github/ictimon/tinyasr/ModelSet;", consumer_symbol):
            if not any(symbol in body for body in dex):
                raise ValueError(f"missing Android binding symbol {symbol}")
        if any(b"Lio/github/ictimon/tinyasr/packs/ParagraphPackKt;" in body for body in dex) != paragraph:
            raise ValueError("unexpected optional paragraph binding")
        if any(b"Lio/github/ictimon/tinyasr/packs/CantonesePackKt;" in body for body in dex):
            raise ValueError("unselected Cantonese binding")
    print("PASS exact selected assets + licenses, common once, ordinary core/pack bindings")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("core", type=Path)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--paragraph", action="store_true")
    args = parser.parse_args()
    verify(args.core, args.apk, args.paragraph)
