#!/usr/bin/env python3
"""Prepare opt-in JVM binding modules and stage verified local-only pack JARs.

Never downloads or publishes. Runs outside the default SDK graph, using an
existing pinned model directory and an already-built isolated SDK leaf.
"""
import argparse
import gzip
import hashlib
import json
import os
import shutil
import stat
import zipfile
from pathlib import Path
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[2]
GROUP = "org.tinyasr.localpacks"
VERSION = "0.0.2-local"
CORE = ("org.tinyasr.g2check", "tinyasr-kmp-jvm", "0.0.1-g2-07")
PINS = {
    "common": ("CommonPack", (), ("silero_vad.onnx.gz", "tinylid.bin.gz", "tinypar.tpar.gz")),
    "latin": ("LatinPack", ("en", "es", "it", "pt"), ("en-es-it-pt.tzf.gz",)),
    "mandarin": ("MandarinPack", ("zh-Hans", "zh-Hant"), ("zh.tzf.gz",)),
    "cantonese": ("CantonesePack", ("yue",), ("yue.tzf.gz",)),
}
# Keep historical shared pin inventory for existing Android/Apple/Web
# generators; the new selectable layout has distinct descriptor identities.
OPTIONAL_PINS = {name: (symbol, languages, tuple(f for f in files if f != "tinypar.tpar.gz"))
                 for name, (symbol, languages, files) in PINS.items()}
OPTIONAL_PINS["paragraph"] = ("ParagraphPack", (), ("tinypar.tpar.gz",))
ROLES = {"asr": "ASR", "vad": "VAD", "lid": "LID", "paragraph": "PARAGRAPH"}
LOCK = json.loads((ROOT / "upstream.lock").read_text())
MODELS = LOCK["models"]
PIN = MODELS["revision"]


def pinned(name):
    item = MODELS["runtime"]["models/" + name]
    return item["hf_lfs"], item["verified_bytes"]["decoded"], ROLES[item["kind"]]


def hash_stream(stream, limit):
    size = 0
    digest = hashlib.sha256()
    while block := stream.read(65536):
        size += len(block)
        if size > limit:
            raise ValueError("input exceeds pinned size")
        digest.update(block)
    return {"size": size, "sha256": digest.hexdigest()}


def verify(path, pin, decoded=None):
    if not stat.S_ISREG(path.lstat().st_mode):
        raise ValueError("regular input required")
    with path.open("rb") as stream:
        actual = hash_stream(stream, pin["size"])
    if actual != {k: pin[k] for k in ("size", "sha256")}:
        raise ValueError(f"input pin differs: {path.name}")
    if decoded:
        with gzip.open(path, "rb") as stream:
            if hash_stream(stream, decoded["size"]) != decoded:
                raise ValueError(f"decoded pin differs: {path.name}")


def asset_records(name, pins=PINS):
    records = []
    for file in pins[name][2]:
        compressed, decoded, role = pinned(file)
        records.append(
            f'    PackAsset(ModelRole.{role}, "{file}", {decoded["size"]}L, '
            f'"{decoded["sha256"]}", ModelEncoding({compressed["size"]}L, "{compressed["sha256"]}")),')
    return records


def optional_revision(name):
    return f"{PIN}-v2-{name}"


def descriptor(name):
    symbol, languages, _ = OPTIONAL_PINS[name]
    records = asset_records(name, OPTIONAL_PINS)
    codes = ", ".join(f'LanguageCode("{code}")' for code in languages)
    dependency = "" if name in ("common","paragraph") else "    dependencies = listOf(CommonPack),\n"
    return (f"package top.aporia.tinyasr.packs\n\nimport top.aporia.tinyasr.*\n\nprivate class {symbol}Anchor\n"
            f"val {symbol}: ModelPack = ModelPack(\n"
            f'    revision = "{optional_revision(name)}",\n    languages = listOf({codes}),\n'
            "    assets = listOf(\n" + "\n".join(records) + "\n    ),\n" + dependency +
            f'    source = BundledModelSource.jar({symbol}Anchor::class.java, "{name}"),\n)\n')


def selection(requested=None):
    """Canonical v2 binding closure; every non-common module needs helper code."""
    if requested is None:
        return tuple(OPTIONAL_PINS)
    if isinstance(requested, str):
        raise ValueError("select at least one pack")
    names = set(requested)
    if not names:
        raise ValueError("select at least one pack")
    if not names <= OPTIONAL_PINS.keys():
        raise ValueError("unknown model pack")
    names.add("common")
    return tuple(name for name in OPTIONAL_PINS if name in names)


def ordinary_path(path, *, directory):
    """Reject symlink components in the physical scratch inputs/outputs."""
    path = path.absolute()
    if ".." in path.parts:
        raise ValueError("noncanonical scratch path")
    for ancestor in reversed((path, *path.parents)):
        mode = ancestor.lstat().st_mode
        if ancestor == path and not directory:
            if not stat.S_ISREG(mode):
                raise ValueError("regular input required")
        elif not stat.S_ISDIR(mode):
            raise ValueError("ordinary directory required (no symlinks)")


def new_output(output):
    outside_checkout(output)
    if output.exists() or output.is_symlink():
        raise ValueError("new scratch output required")
    ordinary_path(output.parent, directory=True)


def prepare(output, requested=None):
    new_output(output)
    selected = selection(requested)
    output.mkdir(mode=0o700)
    for name in selected:
        symbol, _, _ = OPTIONAL_PINS[name]
        module = output / name
        (module / "src").mkdir(parents=True)
        (module / "src" / f"{symbol}.kt").write_text(descriptor(name))
        if name == "common":
            shutil.copyfile(Path(__file__).with_name("BundleSource.kt"), module / "src/BundleSource.kt")
        dep = "" if name == "common" else "  - ../common\n"
        (module / "module.yaml").write_text(
            "product: jvm/lib\nrepositories:\n  - url: mavenLocal\ndependencies:\n"
            f"  - {':'.join(CORE)}\n  - org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2\n" + dep +
            "settings:\n  kotlin:\n    version: 2.5.0\n  jvm:\n    jdk:\n"
            "      version: 21\n      selectionMode: javaHome\n    release: 21\n")
    (output / "project.yaml").write_text("modules:\n" + "".join(f"  - {name}\n" for name in selected))
    shutil.copyfile(ROOT / "kotlin", output / "kotlin")
    (output / "kotlin").chmod(0o755)


def pom(name):
    deps = [CORE]
    if name != "common":
        deps.append((GROUP, "tinyasr-model-common", VERSION))
    dependency = "".join(f"<dependency><groupId>{escape(g)}</groupId><artifactId>{escape(a)}</artifactId>"
                         f"<version>{escape(v)}</version></dependency>" for g, a, v in deps)
    return ("<project><modelVersion>4.0.0</modelVersion>"
            f"<groupId>{GROUP}</groupId><artifactId>tinyasr-model-{name}</artifactId>"
            f"<version>{VERSION}</version><packaging>jar</packaging>"
            f"<dependencies>{dependency}</dependencies></project>\n")


def entry(archive, name, data):
    info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
    info.external_attr = 0o100644 << 16
    info.compress_type = zipfile.ZIP_STORED
    archive.writestr(info, data)


def outside_checkout(output):
    # Reject both the spelling and physical destination before any pin read
    # or mkdir. A Git worktree uses a .git file rather than a directory.
    lexical = output.absolute()
    physical = output.resolve()
    if physical.is_relative_to(ROOT.resolve()):
        raise ValueError("model pack staging must be outside the source checkout")
    for path in (lexical, physical):
        for ancestor in (path, *path.parents):
            marker = ancestor / ".git"
            try:
                marker.lstat()
            except (FileNotFoundError, NotADirectoryError):
                continue
            raise ValueError("model pack staging must be outside Git checkouts/worktrees")


def verify_inputs(models, selected=None):
    # Other platform tools use the original legacy full inventory when no
    # selection is supplied. The JVM producer passes its resolved v2 closure.
    # Verify selected pins and notices before creating output.
    licenses = ROOT / "docs/third-party/licenses"
    verify(licenses / "tinyasr-models-Apache-2.0.txt", MODELS["license_file"])
    for key, filename in (("silero-vad", "silero-vad-MIT.txt"), ("whisper", "whisper-MIT.txt")):
        verify(licenses / filename, LOCK["external_licenses"][key]["license_file"])
    inventory = PINS.values() if selected is None else (OPTIONAL_PINS[name] for name in selected)
    for _, _, files in inventory:
        for file in files:
            compressed, decoded, _ = pinned(file)
            verify(models / file, compressed, decoded)
    return licenses


def binding_entries(build, name):
    symbol, _, _ = OPTIONAL_PINS[name]
    raw = build / "tasks" / f"_{name}_jarJvm" / f"{name}-jvm.jar"
    ordinary_path(raw, directory=False)
    expected = {"META-INF/MANIFEST.MF", f"META-INF/{name}.kotlin_module",
                f"top/aporia/tinyasr/packs/{symbol}Anchor.class", f"top/aporia/tinyasr/packs/{symbol}Kt.class"}
    if name == "common":
        expected.update({"top/aporia/tinyasr/packs/BundledModelSource.class",
                         "top/aporia/tinyasr/packs/BundledModelSource$jar$1$1.class"})
    entries = {}
    with zipfile.ZipFile(raw) as src:
        for item in src.infolist():
            filename = item.filename
            if item.is_dir():
                continue
            if filename in entries or filename not in expected:
                raise ValueError(f"unexpected binding entry: {filename}")
            if item.file_size > 65536:
                raise ValueError("oversized binding entry")
            entries[filename] = src.read(item)
    if entries.keys() != expected:
        raise ValueError("expected binding missing")
    return entries


def stage(build, models, output, requested=None):
    new_output(output)
    selected = selection(requested)
    ordinary_path(build, directory=True)
    ordinary_path(models, directory=True)
    licenses = verify_inputs(models, selected)
    # Snapshot only selected small binding entries; malformed compiled
    # inputs cannot create a partial output or commit receipt.
    bindings = {name: binding_entries(build, name) for name in selected}
    output.mkdir(mode=0o700)
    report = {}
    for name in selected:
        _, _, files = OPTIONAL_PINS[name]
        coord = output / GROUP.replace(".", "/") / f"tinyasr-model-{name}" / VERSION
        coord.mkdir(parents=True)
        stem = f"tinyasr-model-{name}-{VERSION}"
        jar = coord / (stem + ".jar")
        with zipfile.ZipFile(jar, "x") as out:
            for filename, data in bindings[name].items():
                entry(out, filename, data)
            for file in files:
                # Preserve the upstream gzip bytes; don't duplicate or re-encode.
                info = zipfile.ZipInfo(f"tinyasr-models/{name}/{file}", (1980, 1, 1, 0, 0, 0))
                info.external_attr = 0o100644 << 16
                with out.open(info, "w") as dest, (models / file).open("rb") as source:
                    shutil.copyfileobj(source, dest, 65536)
            entry(out, "META-INF/tinyasr-models/LICENSE-SDK.txt", (ROOT / "LICENSE").read_bytes())
            entry(out, "META-INF/tinyasr-models/LICENSE-models.txt", (licenses / "tinyasr-models-Apache-2.0.txt").read_bytes())
            entry(out, "META-INF/tinyasr-models/NOTICE.md", (ROOT / "docs/third-party/NOTICE.md").read_bytes())
            if name == "common":
                for license in ("silero-vad-MIT.txt", "whisper-MIT.txt"):
                    entry(out, "META-INF/tinyasr-models/" + license, (licenses / license).read_bytes())
        # Check actual staged resource bytes (not merely input copies).
        with zipfile.ZipFile(jar) as archive:
            for file in files:
                compressed, _, _ = pinned(file)
                with archive.open(f"tinyasr-models/{name}/{file}") as resource:
                    if hash_stream(resource, compressed["size"]) != {k: compressed[k] for k in ("size", "sha256")}:
                        raise ValueError("staged resource pin differs")
        (coord / (stem + ".pom")).write_text(pom(name))
        with jar.open("rb") as stream:
            report[name] = hash_stream(stream, jar.stat().st_size)
        report[name]["payloadBytes"] = sum(pinned(f)[0]["size"] for f in files)
        report[name]["revision"] = PIN
        report[name]["descriptorRevision"] = optional_revision(name)
    # Commit marker only after every selected JAR has been verified. A
    # failed write cannot publish a truncated receipt. No preexisting
    # output is ever replaced.
    pending = output / ".pack-receipt.pending"
    with pending.open("x") as receipt:
        receipt.write(json.dumps(report, indent=2, sort_keys=True) + "\n")
        receipt.flush()
        os.fsync(receipt.fileno())
    # The output directory was created exclusively by this invocation;
    # no concurrent writer to this trusted local tree is supported.
    os.rename(pending, output / "pack-receipt.json")
    print(json.dumps(report, indent=2, sort_keys=True))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    pre = commands.add_parser("prepare")
    pre.add_argument("--output", type=Path, required=True)
    pre.add_argument("--pack", action="append", choices=tuple(OPTIONAL_PINS), help="Repeat to select packs; defaults to all v2 packs")
    st = commands.add_parser("stage")
    st.add_argument("--build", type=Path, required=True)
    st.add_argument("--models", type=Path, required=True)
    st.add_argument("--output", type=Path, required=True)
    st.add_argument("--pack", action="append", choices=tuple(OPTIONAL_PINS), help="Repeat to select packs; defaults to all v2 packs")
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(args.output, args.pack)
    else:
        stage(args.build, args.models, args.output, args.pack)
