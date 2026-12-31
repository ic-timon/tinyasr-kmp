#!/usr/bin/env python3
"""Opt-in Apple pack descriptor KLIBs + one canonical resource set; local only."""
import argparse
import importlib.util
import json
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
from packs import PINS, PIN, asset_records, outside_checkout, verify_inputs, pinned, verify, hash_stream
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


def descriptor(name):
    _, languages, _ = PINS[name]
    codes = ", ".join(f'LanguageCode("{code}")' for code in languages)
    if name == "common":
        declaration = "internal fun commonPack(packs: AppleModelPacks): ModelPack"
        source = "packs.source"
        dependency = ""
    else:
        declaration = f"val AppleModelPacks.{name}: ModelPack\n    get()"
        source = "source"
        dependency = "    dependencies = listOf(common),\n"
    return (f"package tinyasr.packs\n\nimport tinyasr.*\n\n{declaration} = ModelPack(\n"
            f'    revision = "{PIN}-{name}",\n    languages = listOf({codes}),\n'
            "    assets = listOf(\n" + "\n".join(asset_records(name)) + "\n    ),\n" + dependency +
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


def inspect_pack(path, native, name):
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
                or manifest["unique_name"] != "tinyasr-model-"+name or "interop" in manifest):
            raise ValueError("incorrect pack KLIB target or identity")
        if name != "common" and "tinyasr-model-common" not in manifest["depends"].split():
            raise ValueError("pack lacks common dependency")
    return digest(path)


def compiler_command(konanc, native, output, libs, sources, library=None):
    args = [str(konanc), "-target", native, "-produce", "library" if library else "program", "-o", str(output)]
    if library:
        args += ["-module-name", library]
    for lib in libs:
        args += ["-library", str(lib)]
    return args + [str(source) for source in sources]


def build(a):
    outside_checkout(a.output)
    licenses = verify_inputs(a.models)
    a.output.mkdir(mode=0o700)
    resources = a.output/"resources"
    resources.mkdir()
    bindings = a.output/"bindings"
    bindings.mkdir()
    report = {"resources": {}, "targets": {}}
    for name, (symbol, _, files) in PINS.items():
        source = bindings/(symbol+".kt")
        source.write_text(descriptor(name))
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
    shutil.copyfile(Path(__file__).with_name("AppleModelPacks.kt"), bindings/"AppleModelPacks.kt")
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
        for name, (symbol, _, _) in PINS.items():
            module = "tinyasr-model-"+name
            sources = [bindings/(symbol+".kt")]
            dependencies = libraries.copy()
            if name == "common":
                sources.append(bindings/"AppleModelPacks.kt")
            else:
                dependencies.append(packs/"tinyasr-model-common.klib")
            output = packs/module
            subprocess.run(compiler_command(a.konanc, native, output, dependencies, sources, module), check=True)
            report["targets"][target]["packs"][name] = inspect_pack(output.with_suffix(".klib"), native, name)
    (a.output/"pack-receipt.json").write_text(json.dumps(report, indent=2, sort_keys=True)+"\n")
    print(json.dumps(report, indent=2, sort_keys=True))


def selected_resources(staged, names, host_resources, mac):
    root = host_resources/"TinyASRModels"
    root.mkdir(parents=True)
    for name in names:
        bundle = root/(name+".bundle")
        resources = bundle/"Contents/Resources" if mac else bundle
        resources.mkdir(parents=True)
        info = bundle/"Contents/Info.plist" if mac else bundle/"Info.plist"
        info.write_bytes(plistlib.dumps({"CFBundleIdentifier": "io.github.ictimon.tinyasr.models."+name,
                                        "CFBundleName": name, "CFBundlePackageType": "BNDL",
                                        "CFBundleVersion": "1", "CFBundleInfoDictionaryVersion": "6.0"}))
        files = PINS[name][2]
        notices = ["LICENSE-SDK.txt", "LICENSE-models.txt", "NOTICE.md"]
        if name == "common":
            notices += ["silero-vad-MIT.txt", "whisper-MIT.txt"]
        for filename in (*files, *notices):
            shutil.copyfile(staged/"resources"/name/filename, resources/filename)
            if filename in files:
                compressed, decoded, _ = pinned(filename)
                verify(resources/filename, compressed, decoded)
            else:
                originals = {"LICENSE-SDK.txt": ROOT/"LICENSE",
                             "LICENSE-models.txt": ROOT/"docs/third-party/licenses/tinyasr-models-Apache-2.0.txt",
                             "NOTICE.md": ROOT/"docs/third-party/NOTICE.md",
                             "silero-vad-MIT.txt": ROOT/"docs/third-party/licenses/silero-vad-MIT.txt",
                             "whisper-MIT.txt": ROOT/"docs/third-party/licenses/whisper-MIT.txt"}
                if digest(resources/filename) != digest(originals[filename]):
                    raise ValueError("bundle notice differs")
    return tuple(root.iterdir())


def link(a):
    outside_checkout(a.output)
    receipt = json.loads((a.stage/"pack-receipt.json").read_text())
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
        names = ("common", "latin", "mandarin")
        for name in names:
            source = a.stage/target/"packs"/f"tinyasr-model-{name}.klib"
            if inspect_pack(source, native, name) != record["packs"][name]:
                raise ValueError("pack receipt differs")
            copy = libs/source.name; shutil.copyfile(source, copy); dependencies.append(copy)
        mac = target == "macosArm64"
        app = dest/"ModelPackDemo.app"
        executable_dir = app/"Contents/MacOS" if mac else app
        executable_dir.mkdir(parents=True)
        host_resources = app/"Contents/Resources" if mac else app
        info = app/"Contents/Info.plist" if mac else app/"Info.plist"
        info.write_bytes(plistlib.dumps({"CFBundleIdentifier": "io.github.ictimon.tinyasr.packdemo",
                                        "CFBundleName": "ModelPackDemo", "CFBundleExecutable": "ModelPackDemo.kexe",
                                        "CFBundlePackageType": "APPL", "CFBundleVersion": "1",
                                        "CFBundleInfoDictionaryVersion": "6.0"}))
        source = dest/"Usage.kt"
        shutil.copyfile(Path(__file__).with_name("Usage.kt"), source)
        shutil.copyfile(ROOT/"spikes/g3-04-auto/platforms/NativePcm.kt", dest/"NativePcm.kt")
        subprocess.run(compiler_command(a.konanc, native, executable_dir/"ModelPackDemo", dependencies,
                                        [source, dest/"NativePcm.kt"]), check=True)
        binary = executable_dir/"ModelPackDemo.kexe"
        parser = load_module("apple_mobile", ROOT/"native-build/apple-mobile.py")
        actual, minimum = parser.object_platform(binary.read_bytes(), 2)
        if actual != platform or (not mac and minimum != 0x000f0000):
            raise ValueError("wrong linked app target")
        selected_resources(a.stage, names, host_resources, mac)
        print("PASS link/bundle ONLY", target, "Mach-O platform", actual, digest(binary))
        print("selected compressed payload", sum(pinned(f)[0]["size"] for name in names for f in PINS[name][2]))


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest="command", required=True)
    build_p = sub.add_parser("build")
    for option in ("core-build", "cache", "konanc", "models", "output"):
        build_p.add_argument("--"+option, type=Path, required=True)
    link_p = sub.add_parser("link")
    for option in ("stage", "konanc", "output"):
        link_p.add_argument("--"+option, type=Path, required=True)
    for parser in (build_p, link_p):
        parser.add_argument("--target", choices=TARGETS, action="append", required=True)
    a = p.parse_args()
    if a.command == "build": build(a)
    else: link(a)
