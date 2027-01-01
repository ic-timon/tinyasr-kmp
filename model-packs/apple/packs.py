#!/usr/bin/env python3
"""Opt-in Apple pack descriptor KLIBs + one canonical resource set; local only."""
import argparse
import importlib.util
import json
import os
import plistlib
import shutil
import stat
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "model-packs/jvm"))
from packs import (PINS, PIN, OPTIONAL_PINS, optional_revision, asset_records,
                   outside_checkout, new_output, ordinary_path, selection, verify_inputs, pinned, verify, hash_stream)
sys.path.insert(0, str(ROOT / "native-build"))

TARGETS = {
    "macosArm64": ("macos_arm64", "macosarm64", 1, "macos-arm64"),
    "iosArm64": ("ios_arm64", "iosarm64", 2, "ios-arm64"),
    "iosSimulatorArm64": ("ios_simulator_arm64", "iossimulatorarm64", 7, "ios-simulator-arm64"),
}
DEPS = (("atomicfu", "0.26.1"), ("kotlinx-coroutines-core", "1.10.2"),
        ("kotlinx-serialization-core", "1.11.0"), ("kotlinx-serialization-json", "1.11.0"))


def load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def inventory(layout):
    if layout == "v1":
        return PINS
    if layout == "v2":
        return OPTIONAL_PINS
    raise ValueError("unknown Apple pack layout")


def module_name(name, layout="v1"):
    return "tinyasr-model-"+name+("-v2" if layout=="v2" else "")


def descriptor(name, layout="v1"):
    pins = inventory(layout)
    _, languages, _ = pins[name]
    codes = ", ".join(f'LanguageCode("{code}")' for code in languages)
    if name == "common":
        declaration = "internal fun commonPack(packs: AppleModelPacks): ModelPack"
        source = "packs.source"
        dependency = ""
    else:
        declaration = f"val AppleModelPacks.{name}: ModelPack\n    get()"
        source = "source"
        dependency = "" if name == "paragraph" else "    dependencies = listOf(common),\n"
    revision = optional_revision(name) if layout == "v2" else f"{PIN}-{name}"
    return (f"package top.aporia.tinyasr.packs\n\nimport top.aporia.tinyasr.*\n\n{declaration} = ModelPack(\n"
            f'    revision = "{revision}",\n    languages = listOf({codes}),\n'
            "    assets = listOf(\n" + "\n".join(asset_records(name, pins)) + "\n    ),\n" + dependency +
            f'    source = {source}("{name}"),\n)\n')


def digest(path):
    with path.open("rb") as stream:
        return hash_stream(stream, path.stat().st_size)


def copy_dependencies(build, cache, target, dest):
    native, suffix, _, archive_target = TARGETS[target]
    main = build / "tasks" / f"_tinyasr-kmp_compile{target[0].upper()+target[1:]}Debug/tinyasr-kmp.klib"
    interop = build / "generated/tinyasr-kmp" / target / "cinterop/tinyasr-kmp-cinterop-tinyasr.klib"
    if target == "macosArm64":
        inspect = load_module("apple_mac_inspect", ROOT/"spikes/g2-07-public-native/stage-native.py")
        m, i = inspect.inspect(main, False), inspect.inspect(interop, True)
    else:
        inspect = load_module("apple_ios_inspect", ROOT/"spikes/g4-01-ios-public/link.py")
        records = json.loads((ROOT/"native-build/apple-mobile-attestations.json").read_text())["archives"]
        record = next(r["archive"] for r in records.values() if r["target"] == archive_target)
        m, i = inspect.inspect(main, native, False, record), inspect.inspect(interop, native, True, record)
    if i["unique_name"] not in m["depends"].split():
        raise ValueError("core KLIB missing attested interop")
    paths = [main, interop]
    receipt = json.loads((ROOT/"docs/evidence/G4-ios-maven-receipt.json").read_text())["files"]
    for artifact, version in DEPS:
        module = artifact + "-" + suffix
        directory = cache / ".m2.cache/org/jetbrains/kotlinx" / module / version
        filenames = [module+"-"+version+".klib"]
        if artifact == "atomicfu":
            filenames.append(module+"-"+version+"-cinterop-interop.klib")
        for file in filenames:
            path = directory/file
            if target != "macosArm64":
                want = receipt[module+":"+version][file]
                if digest(path) != want:
                    raise ValueError("iOS dependency digest differs")
            elif not stat.S_ISREG(path.lstat().st_mode):
                raise ValueError("regular cached Mac dependency required")
            paths.append(path)
    libs = []
    for path in paths:
        copy = dest/path.name
        shutil.copyfile(path, copy)
        libs.append(copy)
    return libs


def inspect_pack(path, native, name, layout="v1"):
    if not stat.S_ISREG(path.lstat().st_mode):
        raise ValueError("ordinary KLIB required")
    with zipfile.ZipFile(path) as archive:
        entries = archive.infolist()
        names = [item.filename for item in entries]
        if len(names) != len(set(names)) or sum(item.file_size for item in entries) > 2*1024*1024:
            raise ValueError("unexpected pack KLIB size/duplicate")
        if any(n.startswith("/") or "\\" in n or ".." in n.split("/") or (not item.is_dir() and any(segment in n for segment in ("/included/", "/native/", "/resources/")))
               or n.endswith((".gz", ".tzf", ".onnx", ".tpar", ".a"))
               or item.flag_bits & 1 or stat.S_ISLNK(item.external_attr >> 16)
               for n, item in zip(names, entries)):
            raise ValueError("unexpected pack KLIB payload")
        rows = [line.split("=", 1) for line in archive.read("default/manifest").decode().splitlines()]
        manifest = dict(rows)
        if (len(rows) != len(manifest) or manifest["native_targets"] != native
                or manifest["compiler_version"] != "2.5.0" or manifest["builtins_platform"] != "NATIVE"
                or manifest["unique_name"] != module_name(name, layout) or "interop" in manifest):
            raise ValueError("incorrect pack KLIB target or identity")
        if name != "common" and module_name("common", layout) not in manifest["depends"].split():
            raise ValueError("pack lacks common dependency")
    return digest(path)


def compiler_command(konanc, native, output, libs, sources, library=None):
    args = [str(konanc), "-target", native, "-produce", "library" if library else "program", "-o", str(output)]
    if library:
        args += ["-module-name", library]
    for lib in libs:
        args += ["-library", str(lib)]
    return args + [str(source) for source in sources]


def build_selection(layout, requested=None):
    pins = inventory(layout)
    if requested is None:
        return tuple(pins)
    if layout != "v2":
        raise ValueError("selective Apple packs require explicit v2 layout")
    return selection(requested)


def build(a):
    pins = inventory(a.layout)
    new_output(a.output)
    selected = build_selection(a.layout, getattr(a, "pack", None))
    if not a.target or len(set(a.target)) != len(a.target):
        raise ValueError("choose distinct Apple targets")
    ordinary_path(a.models, directory=True)
    ordinary_path(a.core_build, directory=True)
    ordinary_path(a.cache, directory=True)
    licenses = verify_inputs(a.models, selected if a.layout == "v2" else None)
    a.output.mkdir(mode=0o700)
    resources = a.output/"resources"
    resources.mkdir()
    bindings = a.output/"bindings"
    bindings.mkdir()
    report = {"resources": {}, "targets": {}}
    if a.layout == "v2": report["layout"] = "v2"
    for name in selected:
        symbol, _, files = pins[name]
        source = bindings/(symbol+".kt")
        source.write_text(descriptor(name, a.layout))
        dest = resources/name
        dest.mkdir()
        report["resources"][name] = {}
        for file in files:
            compressed, decoded, _ = pinned(file)
            shutil.copyfile(a.models/file, dest/file)
            verify(dest/file, compressed, decoded)
            report["resources"][name][file] = digest(dest/file)
        for source_file, filename in ((ROOT/"LICENSE", "LICENSE-SDK.txt"),
                                       (licenses/"tinyasr-models-Apache-2.0.txt", "LICENSE-models.txt"),
                                       (ROOT/"docs/third-party/NOTICE.md", "NOTICE.md")):
            shutil.copyfile(source_file, dest/filename)
        if name == "common":
            for filename in ("silero-vad-MIT.txt", "whisper-MIT.txt"):
                shutil.copyfile(licenses/filename, dest/filename)
    # Preserve the historical v1 source and receipt byte layout. The v2
    # source only extends its fixed allowlist for the new paragraph bundle.
    source = Path(__file__).with_name("AppleModelPacks.kt")
    holder = bindings/"AppleModelPacks.kt"
    if a.layout == "v1":
        shutil.copyfile(source, holder)
    else:
        text = source.read_text()
        old = 'setOf("common", "latin", "mandarin", "cantonese")'
        if text.count(old) != 1:
            raise ValueError("unexpected Apple holder source template")
        holder.write_text(text.replace(old, 'setOf("common", "latin", "mandarin", "cantonese", "paragraph")'))
    for target in a.target:
        native, _, _, _ = TARGETS[target]
        dest = a.output/target
        dest.mkdir()
        deps = dest/"dependencies"
        deps.mkdir()
        libraries = copy_dependencies(a.core_build, a.cache, target, deps)
        report["targets"][target] = {"dependencies": {lib.name: digest(lib) for lib in libraries}, "packs": {}}
        packs = dest/"packs"
        packs.mkdir()
        for name in selected:
            symbol, _, _ = pins[name]
            module = module_name(name, a.layout)
            sources = [bindings/(symbol+".kt")]
            dependencies = libraries.copy()
            if name == "common":
                sources.append(bindings/"AppleModelPacks.kt")
            else:
                dependencies.append(packs/(module_name("common", a.layout)+".klib"))
            output = packs/module
            subprocess.run(compiler_command(a.konanc, native, output, dependencies, sources, module), check=True)
            report["targets"][target]["packs"][name] = inspect_pack(output.with_suffix(".klib"), native, name, a.layout)
    pending = a.output / ".pack-receipt.pending"
    with pending.open("x") as stream:
        stream.write(json.dumps(report, indent=2, sort_keys=True) + "\n")
        stream.flush()
        os.fsync(stream.fileno())
    os.rename(pending, a.output / "pack-receipt.json")
    print(json.dumps(report, indent=2, sort_keys=True))


def load_receipt(staged, layout):
    inventory(layout)
    ordinary_path(staged, directory=True)
    path = staged / "pack-receipt.json"
    ordinary_path(path, directory=False)
    if path.stat().st_size > 128 * 1024:
        raise ValueError("oversized Apple pack receipt")
    receipt = json.loads(path.read_text())
    if receipt.get("layout", "v1") != layout:
        raise ValueError("Apple resource stage/layout differs")
    return receipt


def resource_notices(name):
    originals = {"LICENSE-SDK.txt": ROOT/"LICENSE",
                 "LICENSE-models.txt": ROOT/"docs/third-party/licenses/tinyasr-models-Apache-2.0.txt",
                 "NOTICE.md": ROOT/"docs/third-party/NOTICE.md"}
    if name == "common":
        for filename in ("silero-vad-MIT.txt", "whisper-MIT.txt"):
            originals[filename] = ROOT/"docs/third-party/licenses"/filename
    return originals


def validate_selection(staged, names, receipt, layout):
    pins = inventory(layout)
    if not names or "common" not in names or len(set(names)) != len(names) or not set(names) <= pins.keys():
        raise ValueError("invalid Apple resource selection")
    if not set(names) <= receipt["resources"].keys():
        raise ValueError("selected Apple resources missing from receipt")
    for name in names:
        files = pins[name][2]
        record = receipt["resources"][name]
        if set(record) != set(files):
            raise ValueError("selected Apple resource inventory differs")
        for filename in files:
            source = staged/"resources"/name/filename
            ordinary_path(source, directory=False)
            compressed, decoded, _ = pinned(filename)
            if record[filename] != {k:compressed[k] for k in ("size", "sha256")}:
                raise ValueError("selected Apple resource receipt differs")
            verify(source, compressed, decoded)
        for filename, original in resource_notices(name).items():
            source = staged/"resources"/name/filename
            ordinary_path(source, directory=False)
            if digest(source) != digest(original):
                raise ValueError("bundle notice differs")


def selected_resources(staged, names, host_resources, mac, layout="v1"):
    pins = inventory(layout)
    receipt = load_receipt(staged, layout)
    root = host_resources/"TinyASRModels"
    new_output(root)
    validate_selection(staged, names, receipt, layout)
    root.mkdir()
    for name in names:
        bundle = root/(name+".bundle")
        resources = bundle/"Contents/Resources" if mac else bundle
        resources.mkdir(parents=True)
        info = bundle/"Contents/Info.plist" if mac else bundle/"Info.plist"
        info.write_bytes(plistlib.dumps({"CFBundleIdentifier": "top.aporia.tinyasr.models."+name+(".v2" if layout=="v2" else ""),
                                        "CFBundleName": name, "CFBundlePackageType": "BNDL",
                                        "CFBundleVersion": "2" if layout=="v2" else "1", "CFBundleInfoDictionaryVersion": "6.0"}))
        files = pins[name][2]
        notices = resource_notices(name)
        for filename in (*files, *notices):
            shutil.copyfile(staged/"resources"/name/filename, resources/filename)
            if filename in files:
                compressed, decoded, _ = pinned(filename)
                verify(resources/filename, compressed, decoded)
            elif digest(resources/filename) != digest(notices[filename]):
                raise ValueError("bundle notice differs")
    return tuple(root.iterdir())


def link_selection(layout, requested, paragraph):
    if requested is not None and layout != "v2":
        raise ValueError("selective Apple packs require explicit v2 layout")
    if paragraph and layout != "v2":
        raise ValueError("Apple stage/layout selection differs")
    names = selection(["latin", "mandarin"] if requested is None else requested)
    if paragraph:
        names = selection((*names, "paragraph"))
    # The demonstration app is intentionally limited to these concrete
    # source-free sample recipes; arbitrary packs may be staged and linked
    # by a host with its own application source.
    if names not in (("common","latin"), ("common","latin","paragraph"),
                     ("common","latin","mandarin"), ("common","latin","mandarin","paragraph")):
        raise ValueError("Apple demo supports Latin or Latin/Mandarin, optionally paragraph")
    return names


def validate_link(staged, target, names, receipt, layout):
    native, suffix, _, _ = TARGETS[target]
    if target not in receipt["targets"]:
        raise ValueError("selected Apple target missing from receipt")
    record = receipt["targets"][target]
    expected_dependencies = {"tinyasr-kmp.klib", "tinyasr-kmp-cinterop-tinyasr.klib"}
    for artifact, version in DEPS:
        module = artifact+"-"+suffix+"-"+version
        expected_dependencies.add(module+".klib")
        if artifact == "atomicfu":
            expected_dependencies.add(module+"-cinterop-interop.klib")
    if set(record["dependencies"]) != expected_dependencies:
        raise ValueError("Apple dependency receipt inventory differs")
    if not set(names) <= record["packs"].keys():
        raise ValueError("selected Apple binding missing from receipt")
    for filename, want in record["dependencies"].items():
        source = staged/target/"dependencies"/filename
        ordinary_path(source, directory=False)
        if digest(source) != want:
            raise ValueError("dependency receipt differs")
    for name in names:
        source = staged/target/"packs"/(module_name(name,layout)+".klib")
        ordinary_path(source, directory=False)
        if inspect_pack(source,native,name,layout) != record["packs"][name]:
            raise ValueError("pack receipt differs")


def link(a):
    new_output(a.output)
    receipt = load_receipt(a.stage, a.layout)
    pins = inventory(a.layout)
    names = link_selection(a.layout, getattr(a, "pack", None), a.paragraph)
    if not a.target or len(set(a.target)) != len(a.target):
        raise ValueError("choose distinct Apple targets")
    validate_selection(a.stage, names, receipt, a.layout)
    for target in a.target:
        validate_link(a.stage, target, names, receipt, a.layout)
    a.output.mkdir(mode=0o700)
    for target in a.target:
        native, _, platform, _ = TARGETS[target]
        record = receipt["targets"][target]
        dest = a.output/target
        dest.mkdir()
        libs = dest/"libraries"; libs.mkdir()
        dependencies = []
        for filename, want in record["dependencies"].items():
            source = a.stage/target/"dependencies"/filename
            if digest(source) != want: raise ValueError("dependency receipt differs")
            copy = libs/filename; shutil.copyfile(source, copy); dependencies.append(copy)
        for name in names:
            source = a.stage/target/"packs"/(module_name(name, a.layout)+".klib")
            if inspect_pack(source, native, name, a.layout) != record["packs"][name]:
                raise ValueError("pack receipt differs")
            copy = libs/source.name; shutil.copyfile(source, copy); dependencies.append(copy)
        mac = target == "macosArm64"
        app = dest/"ModelPackDemo.app"
        executable_dir = app/"Contents/MacOS" if mac else app
        executable_dir.mkdir(parents=True)
        host_resources = app/"Contents/Resources" if mac else app
        info = app/"Contents/Info.plist" if mac else app/"Info.plist"
        info.write_bytes(plistlib.dumps({"CFBundleIdentifier": "top.aporia.tinyasr.packdemo",
                                        "CFBundleName": "ModelPackDemo", "CFBundleExecutable": "ModelPackDemo.kexe",
                                        "CFBundlePackageType": "APPL", "CFBundleVersion": "1",
                                        "CFBundleInfoDictionaryVersion": "6.0"}))
        source = dest/"Usage.kt"
        sample = ("Latin" if "mandarin" not in names else "") + ("Paragraph" if "paragraph" in names else "") + "Usage.kt"
        shutil.copyfile(Path(__file__).with_name(sample), source)
        shutil.copyfile(ROOT/"spikes/g3-04-auto/platforms/NativePcm.kt", dest/"NativePcm.kt")
        subprocess.run(compiler_command(a.konanc, native, executable_dir/"ModelPackDemo", dependencies,
                                        [source, dest/"NativePcm.kt"]), check=True)
        binary = executable_dir/"ModelPackDemo.kexe"
        parser = load_module("apple_mobile", ROOT/"native-build/apple-mobile.py")
        actual, minimum = parser.object_platform(binary.read_bytes(), 2)
        if actual != platform or (not mac and minimum != 0x000f0000):
            raise ValueError("wrong linked app target")
        host_resources.mkdir(exist_ok=True)
        selected_resources(a.stage, names, host_resources, mac, a.layout)
        print("PASS link/bundle ONLY", target, "Mach-O platform", actual, digest(binary))
        print("selected compressed payload", sum(pinned(f)[0]["size"] for name in names for f in pins[name][2]))


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest="command", required=True)
    build_p = sub.add_parser("build")
    for option in ("core-build", "cache", "konanc", "models", "output"):
        build_p.add_argument("--"+option, type=Path, required=True)
    link_p = sub.add_parser("link")
    for option in ("stage", "konanc", "output"):
        link_p.add_argument("--"+option, type=Path, required=True)
    link_p.add_argument("--paragraph", action="store_true")
    for parser in (build_p, link_p):
        parser.add_argument("--pack", choices=OPTIONAL_PINS, action="append")
        parser.add_argument("--layout", choices=("v1", "v2"), default="v1")
        parser.add_argument("--target", choices=TARGETS, action="append", required=True)
    a = p.parse_args()
    if a.command == "build": build(a)
    else: link(a)
