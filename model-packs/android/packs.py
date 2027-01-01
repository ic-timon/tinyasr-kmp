#!/usr/bin/env python3
"""Explicit local Android AAR pack adapter; no device, downloads or publishing."""
import argparse
import json
import os
import shutil
import sys
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "model-packs/jvm"))
from packs import (OPTIONAL_PINS, optional_revision, asset_records, new_output, ordinary_path, selection, verify_inputs,
                   pinned, hash_stream, entry)  # shared exact pins and staging guard

GROUP = "org.tinyasr.localpacks"
VERSION = "0.0.2-local"
CORE = (GROUP, "tinyasr-kmp-android-local", VERSION)
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def module_name(name):
    return f"tinyasr-model-{name}-android"


def descriptor(name):
    symbol, languages, _ = OPTIONAL_PINS[name]
    codes = ", ".join(f'LanguageCode("{code}")' for code in languages)
    if name == "common":
        declaration = "internal fun commonPack(packs: AndroidModelPacks): ModelPack"
        source = "packs.source"
        dependency = ""
    else:
        declaration = f"val AndroidModelPacks.{name}: ModelPack\n    get()"
        source = "source"
        dependency = "" if name == "paragraph" else "    dependencies = listOf(common),\n"
    return (f"package top.aporia.tinyasr.packs\n\nimport top.aporia.tinyasr.*\n\n{declaration} = ModelPack(\n"
            f'    revision = "{optional_revision(name)}",\n    languages = listOf({codes}),\n'
            "    assets = listOf(\n" + "\n".join(asset_records(name, OPTIONAL_PINS)) + "\n    ),\n" + dependency +
            f'    source = {source}("{name}"),\n)\n')


def module(name):
    dep = "" if name == "common" else "  - ../common\n"
    return ("product:\n  type: kmp/lib\n  platforms: [android]\nrepositories:\n  - url: mavenLocal\ndependencies:\n"
            f"  - {':'.join(CORE)}\n  - org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2\n" + dep +
            "settings:\n  kotlin:\n    version: 2.5.0\n  jvm:\n    jdk:\n"
            "      version: 21\n      selectionMode: javaHome\n    release: 21\n"
            f"  android:\n    namespace: top.aporia.tinyasr.packs.{name}\n"
            "    minSdk: 23\n    compileSdk: 36\n    targetSdk: 36\n    buildToolsVersion: \"36.0.0\"\n")


def prepare(output, requested=None):
    new_output(output)
    selected = selection(requested)
    output.mkdir(mode=0o700)
    for name in selected:
        symbol, _, _ = OPTIONAL_PINS[name]
        target = output / name
        (target / "src@android").mkdir(parents=True)
        (target / "src@android" / f"{symbol}.kt").write_text(descriptor(name))
        if name == "common":
            shutil.copyfile(Path(__file__).with_name("AndroidModelPacks.kt"), target / "src@android/AndroidModelPacks.kt")
        (target / "module.yaml").write_text(module(name))
    (output / "project.yaml").write_text("modules:\n" + "".join(f"  - {name}\n" for name in sorted(selected)))
    shutil.copyfile(ROOT / "kotlin", output / "kotlin")
    (output / "kotlin").chmod(0o755)


def pom(coordinate, deps):
    group, artifact, version = coordinate
    dependencies = "".join(
        f"<dependency><groupId>{g}</groupId><artifactId>{a}</artifactId><version>{v}</version>"
        f"<scope>{scope}</scope></dependency>" for g, a, v, scope in deps)
    return ("<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
            f"<groupId>{group}</groupId><artifactId>{artifact}</artifactId><version>{version}</version>"
            f"<packaging>aar</packaging><dependencies>{dependencies}</dependencies></project>\n")


def write_coordinate(repo, coordinate, aar, dependencies):
    group, artifact, version = coordinate
    directory = repo / group.replace(".", "/") / artifact / version
    directory.mkdir(parents=True)
    stem = directory / f"{artifact}-{version}"
    shutil.copyfile(aar, Path(str(stem)+".aar"))
    Path(str(stem)+".pom").write_text(pom(coordinate, dependencies))
    return Path(str(stem)+".aar")


def prepare_core(core, output):
    new_output(output)
    ordinary_path(core, directory=False)
    # Core must already be the actual attested current Android AAR output.
    with zipfile.ZipFile(core) as archive:
        import io
        with zipfile.ZipFile(io.BytesIO(archive.read("libs/tinyasr-kmp-jvm.jar"))) as classes:
            if not {"top/aporia/tinyasr/ModelPack.class", "top/aporia/tinyasr/ModelSet.class", "top/aporia/tinyasr/ModelSource.class"}.issubset(classes.namelist()):
                raise ValueError("Android core predates composed models")
        if {name for name in archive.namelist() if name.endswith(".so")} != {
            "jni/arm64-v8a/libtinyasr-jni.so", "jni/x86_64/libtinyasr-jni.so"
        }:
            raise ValueError("Android core JNI set differs")
    output.mkdir(mode=0o700)
    deps = (("org.jetbrains.kotlinx", "kotlinx-serialization-json-jvm", "1.11.0", "runtime"),
            ("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.10.2", "compile"),
            *(("org.jetbrains.kotlin", name, "2.5.0", "runtime")
              for name in ("kotlin-stdlib", "kotlin-stdlib-jdk7", "kotlin-stdlib-jdk8")))
    write_coordinate(output, CORE, core, deps)


def validate_raw(archive, name, symbol):
    files = [item.filename for item in archive.infolist() if not item.is_dir()]
    if len(files) != len(set(files)) or set(files) != {"AndroidManifest.xml", f"libs/{name}-jvm.jar"}:
        raise ValueError("unexpected binding AAR payload")
    manifest = ET.fromstring(archive.read("AndroidManifest.xml"))
    if (manifest.tag != "manifest" or manifest.attrib != {"package": f"top.aporia.tinyasr.packs.{name}"}
            or len(manifest) != 1 or manifest[0].tag != "uses-sdk" or len(manifest[0]) != 0
            or manifest[0].attrib != {ANDROID_NS+"minSdkVersion": "23", ANDROID_NS+"targetSdkVersion": "36"}):
        raise ValueError("unexpected binding Android manifest")
    import io
    with zipfile.ZipFile(io.BytesIO(archive.read(f"libs/{name}-jvm.jar"))) as classes:
        expected = {"META-INF/MANIFEST.MF", f"META-INF/{name}.kotlin_module",
                    f"top/aporia/tinyasr/packs/{symbol}Kt.class"}
        if name == "common":
            expected.update({"top/aporia/tinyasr/packs/AndroidModelPacks.class",
                             "top/aporia/tinyasr/packs/AndroidModelPacks$source$1$1.class"})
        names = [item.filename for item in classes.infolist() if not item.is_dir()]
        if len(names) != len(set(names)) or set(names) != expected:
            raise ValueError(f"unexpected code entries in {name} binding: {sorted(names)}")
    return files


def stage(build, models, output, requested=None):
    new_output(output)
    selected = selection(requested)
    ordinary_path(build, directory=True)
    ordinary_path(models, directory=True)
    licenses = verify_inputs(models, selected)
    bindings = {}
    for name in selected:
        symbol, _, _ = OPTIONAL_PINS[name]
        raw = build / "tasks" / f"_{name}_aarAndroidDebug" / f"{name}-jvm.aar"
        ordinary_path(raw, directory=False)
        with zipfile.ZipFile(raw) as src:
            bindings[name] = {filename: src.read(filename) for filename in validate_raw(src, name, symbol)}
    output.mkdir(mode=0o700)
    report = {}
    for name in selected:
        _, _, files = OPTIONAL_PINS[name]
        artifact = module_name(name)
        coord = output / GROUP.replace(".", "/") / artifact / VERSION
        coord.mkdir(parents=True)
        stem = coord / f"{artifact}-{VERSION}"
        aar = Path(str(stem) + ".aar")
        with zipfile.ZipFile(aar, "x") as out:
            for filename, data in bindings[name].items():
                entry(out, filename, data)
            for file in files:
                info = zipfile.ZipInfo(f"assets/tinyasr-models/{name}/{file}.pack", (1980, 1, 1, 0, 0, 0))
                info.external_attr = 0o100644 << 16
                with out.open(info, "w") as dest, (models / file).open("rb") as source:
                    shutil.copyfileobj(source, dest, 65536)
            prefix = f"assets/tinyasr-model-licenses/{name}/"
            entry(out, prefix+"LICENSE-SDK.txt", (ROOT / "LICENSE").read_bytes())
            entry(out, prefix+"LICENSE-models.txt", (licenses/"tinyasr-models-Apache-2.0.txt").read_bytes())
            entry(out, prefix+"NOTICE.md", (ROOT/"docs/third-party/NOTICE.md").read_bytes())
            if name == "common":
                for license in ("silero-vad-MIT.txt", "whisper-MIT.txt"):
                    entry(out, prefix+license, (licenses/license).read_bytes())
        with zipfile.ZipFile(aar) as archive:
            for file in files:
                compressed, _, _ = pinned(file)
                with archive.open(f"assets/tinyasr-models/{name}/{file}.pack") as resource:
                    if hash_stream(resource, compressed["size"]) != {k: compressed[k] for k in ("size","sha256")}:
                        raise ValueError("staged Android resource pin differs")
        dependencies = [(*CORE, "compile")]
        if name != "common":
            dependencies.append((GROUP, module_name("common"), VERSION, "compile"))
        Path(str(stem)+".pom").write_text(pom((GROUP, artifact, VERSION), dependencies))
        with aar.open("rb") as stream:
            report[name] = hash_stream(stream, aar.stat().st_size)
        report[name]["payloadBytes"] = sum(pinned(f)[0]["size"] for f in files)
    pending = output / ".pack-receipt.pending"
    with pending.open("x") as stream:
        stream.write(json.dumps(report, indent=2, sort_keys=True) + "\n")
        stream.flush()
        os.fsync(stream.fileno())
    os.rename(pending, output / "pack-receipt.json")
    print(json.dumps(report, indent=2, sort_keys=True))


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest="command", required=True)
    pre = sub.add_parser("prepare"); pre.add_argument("--output", type=Path, required=True)
    pre.add_argument("--pack", action="append", choices=OPTIONAL_PINS)
    core = sub.add_parser("core"); core.add_argument("--aar", type=Path, required=True); core.add_argument("--output", type=Path, required=True)
    st = sub.add_parser("stage"); st.add_argument("--build", type=Path, required=True)
    st.add_argument("--models", type=Path, required=True); st.add_argument("--output", type=Path, required=True)
    st.add_argument("--pack", action="append", choices=OPTIONAL_PINS)
    a = p.parse_args()
    if a.command == "prepare":
        prepare(a.output, a.pack)
    elif a.command == "core":
        prepare_core(a.aar, a.output)
    else:
        stage(a.build, a.models, a.output, a.pack)
