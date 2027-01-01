#!/usr/bin/env python3
"""Generate opt-in wasmJs binding modules and verified private static resources."""
import argparse
import json
import os
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "model-packs/jvm"))
from packs import PINS, PIN, new_output, ordinary_path, verify_inputs, pinned, verify

GROUP = "org.tinyasr.localweb"
VERSION = "0.0.1-development"
CORE = f"{GROUP}:tinyasr-kmp:{VERSION}"
# Default common remains VAD/LID-only; formatting is explicit shared pack.
WEB = {name: (symbol, languages, tuple(f for f in files if f != "tinypar.tpar.gz"))
       for name, (symbol, languages, files) in PINS.items()}
WEB["paragraph"] = ("ParagraphPack", (), ("tinypar.tpar.gz",))
LANGUAGES = ("latin","mandarin","cantonese")


def private_output(output):
    new_output(output)
    if not output.resolve().is_relative_to(Path("/tmp").resolve()):
        raise ValueError("use a new private scratch destination")


def record(file):
    compressed, decoded, role = pinned(file)
    return (f'PackAsset(ModelRole.{role}, "{file}", {decoded["size"]}L, "{decoded["sha256"]}", '
            f'ModelEncoding({compressed["size"]}L, "{compressed["sha256"]}"))')


def descriptor(name):
    symbol, languages, files = WEB[name]
    codes = ", ".join(f'LanguageCode("{code}")' for code in languages)
    assets = ",\n        ".join(record(f) for f in files)
    dependency = "" if name in ("common","paragraph") else "    dependencies = listOf(CommonPack),\n"
    return (f"package top.aporia.tinyasr.packs\n\nimport top.aporia.tinyasr.*\n\nval {symbol}: ModelPack = ModelPack(\n"
            f'    revision = "{PIN}-web-{name}",\n    languages = listOf({codes}),\n'
            f"    assets = listOf(\n        {assets},\n    ),\n{dependency})\n")


def module(name):
    dependencies = f"  - {CORE}:\n      exported: true\n"
    if name in LANGUAGES:
        dependencies += "  - ../tinyasr-model-common:\n      exported: true\n"
    return ("product:\n  type: kmp/lib\n  platforms: [wasmJs]\n"
            "repositories:\n  - url: mavenLocal\n    publish: true\n"
            f"dependencies:\n{dependencies}settings:\n  kotlin:\n    version: 2.5.0\n"
            f"  publishing:\n    enabled: true\n    group: {GROUP}\n    version: {VERSION}\n"
            "    pom:\n      licenses:\n        - name: Apache License, Version 2.0\n"
            "          url: https://www.apache.org/licenses/LICENSE-2.0\n")


def selection(packs, paragraph=False):
    if (not packs or isinstance(packs, str) or
            any(name not in LANGUAGES for name in packs) or len(set(packs)) != len(packs)):
        raise ValueError("choose distinct language packs")
    return ("common", *packs, *(("paragraph",) if paragraph else ()))


def prepare(output, packs=None, paragraph=False):
    private_output(output)
    selected = tuple(WEB) if packs is None else selection(packs, paragraph)
    output.mkdir(mode=0o700)
    for name in selected:
        symbol, _, _ = WEB[name]
        target = output / f"tinyasr-model-{name}"
        (target / "src").mkdir(parents=True)
        (target / "src" / f"{symbol}.kt").write_text(descriptor(name))
        (target / "module.yaml").write_text(module(name))
        if name == "common":
            # The source helper has a fixed, generated set of exact asset
            # descriptors and relative resource paths, no reflection/scanning.
            entries = ",\n    ".join(f'{record(file)} to "{name}/{file}.pack"'
                                     for name, (_, _, files) in WEB.items() for file in files)
            helper = (Path(__file__).with_name("WebPackSource.kt").read_text()
                      .replace("/* GENERATED_ENTRIES */", entries))
            (target / "src" / "WebPackSource.kt").write_text(helper)
    (output / "project.yaml").write_text("modules:\n" + "".join(
        f"  - tinyasr-model-{name}\n" for name in selected))
    shutil.copyfile(ROOT / "kotlin", output / "kotlin")
    (output / "kotlin").chmod(0o755)


def stage(models, output, packs, paragraph=False):
    private_output(output)
    selected = selection(packs, paragraph)
    ordinary_path(models, directory=True)
    licenses = verify_inputs(models, selected)
    output.mkdir(mode=0o700)
    receipt = {}
    for name in selected:
        _, _, files = WEB[name]
        directory = output / "tinyasr-models" / name
        directory.mkdir(parents=True)
        for file in files:
            compressed, decoded, _ = pinned(file)
            # Opaque suffix prevents hosts guessing Content-Encoding from .gz.
            dest = directory / (file + ".pack")
            shutil.copyfile(models / file, dest)
            verify(dest, compressed, decoded)
            receipt[str(dest.relative_to(output))] = {k: compressed[k] for k in ("size", "sha256")}
        for src, filename in ((ROOT/"LICENSE","LICENSE-SDK.txt"),(ROOT/"NOTICE","NOTICE.txt"),
                              (ROOT/"docs/third-party/NOTICE.md","NOTICE-MODELS.md"),
                              (licenses/"tinyasr-models-Apache-2.0.txt","LICENSE-MODELS.txt")):
            shutil.copyfile(src,directory/filename)
        if name == "common":
            shutil.copyfile(licenses/"silero-vad-MIT.txt",directory/"LICENSE-SILERO.txt")
            shutil.copyfile(licenses/"whisper-MIT.txt",directory/"LICENSE-WHISPER.txt")
    pending = output / ".receipt.pending"
    with pending.open("x") as stream:
        stream.write(json.dumps(receipt, sort_keys=True, indent=2) + "\n")
        stream.flush()
        os.fsync(stream.fileno())
    os.rename(pending, output / "receipt.json")


def main():
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="action",required=True)
    gen=sub.add_parser("prepare");gen.add_argument("--output",type=Path,required=True)
    gen.add_argument("--packs", choices=LANGUAGES, nargs="+")
    gen.add_argument("--paragraph", action="store_true")
    st=sub.add_parser("stage");st.add_argument("--models",type=Path,required=True);st.add_argument("--output",type=Path,required=True)
    st.add_argument("--packs",choices=LANGUAGES,nargs="+",required=True)
    st.add_argument("--paragraph",action="store_true",help="explicit optional paragraph static resource")
    a=p.parse_args()
    if a.action=="prepare": prepare(a.output, a.packs, a.paragraph)
    else: stage(a.models,a.output,a.packs,a.paragraph)


if __name__=="__main__": main()
