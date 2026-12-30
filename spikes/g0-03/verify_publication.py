#!/usr/bin/env python3
"""Verify the pinned fixture Maven publication graph, metadata and digests.

The contract is declared independently of the input publication. In particular,
a root that omits a target is invalid even if all remaining links are valid.
"""
import argparse
import hashlib
import json
import xml.etree.ElementTree as ET
from pathlib import Path

GROUP = Path("org/tinyasr/g0spike")
GROUP_ID = "org.tinyasr.g0spike"
VERSION = "0.0.1"
ROOT = "g0-bridge"
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
ALGORITHMS = ("md5", "sha1", "sha256", "sha512")
PACKAGING = {
    ROOT: "pom",
    "g0-bridge-android": "aar",
    "g0-bridge-jvm": "jar",
    "g0-bridge-macosarm64": "klib",
    "g0-bridge-wasm-js": "klib",
    "g0-desktop-runtime": "jar",
    "g0-web-assets": "jar",
}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def coordinate(module):
    return {"group": GROUP_ID, "module": module, "version": VERSION}


def module_url(module):
    return f"../../{module}/{VERSION}/{module}-{VERSION}.module"


def kotlin_attributes(platform, usage, environment, **extra):
    return {"org.gradle.category": "library", "org.gradle.jvm.environment": environment,
            "org.gradle.usage": usage, "org.jetbrains.kotlin.platform.type": platform, **extra}


def single_file(name, module, extension):
    return {"name": f"{name}-{VERSION}.{extension}",
            "url": f"{module}-{VERSION}.{extension}"}


def variant(name, attrs, files, dependencies=()):
    return {"name": name, "attributes": attrs, "files": files,
            "dependencies": [{"group": "org.jetbrains.kotlin", "module": dep,
                              "version": {"requires": "2.5.0"}} for dep in dependencies]}


def graph_contract():
    """Expected 0.15.0/2.5.0 fixture graph, not learned from candidate bytes."""
    contract = {ROOT: [
        variant("metadataApiElements", kotlin_attributes("common", "kotlin-metadata", "non-jvm"),
                [single_file("g0-bridge-metadata", ROOT, "jar")])
    ]}
    for suffix, platform, env, ext in (
        ("android", "androidJvm", "android", "aar"),
        ("jvm", "jvm", "standard-jvm", "jar"),
    ):
        module = f"{ROOT}-{suffix}"
        native_file = single_file(f"{ROOT}-{suffix}Main", module, ext)
        contract[module] = [
            variant(f"{suffix}{kind}Elements-published",
                    kotlin_attributes(platform, f"java-{kind.lower()}", env,
                                        **{"org.gradle.libraryelements": ext}),
                    [native_file],
                    () if kind == "Api" else
                    ("kotlin-stdlib", "kotlin-stdlib-jdk7", "kotlin-stdlib-jdk8")
                    if suffix == "android" else ("kotlin-stdlib",))
            for kind in ("Api", "Runtime")
        ]
    module = f"{ROOT}-macosarm64"
    contract[module] = [
        variant("macosArm64ApiElements-published",
                kotlin_attributes("native", "kotlin-api", "non-jvm",
                                    **{"artifactType": "org.jetbrains.kotlin.klib",
                                       "org.jetbrains.kotlin.native.target": "macos_arm64"}),
                [single_file(f"{ROOT}-macosArm64Main", module, "klib"),
                 {"name": f"{ROOT}-macosArm64Cinterop-g0stubMain-{VERSION}.klib",
                  "url": f"{module}-{VERSION}-cinterop-g0stub.klib"}],
                ("kotlin-stdlib",))
    ]
    module = f"{ROOT}-wasm-js"
    contract[module] = [
        variant(f"wasmJs{kind}Elements-published",
                kotlin_attributes("wasm", f"kotlin-{kind.lower()}", "non-jvm",
                                    **{"org.jetbrains.kotlin.wasm.target": "js"}),
                [single_file(f"{ROOT}-wasmJsMain", module, "klib")],
                () if kind == "Api" else ("kotlin-stdlib",))
        for kind in ("Api", "Runtime")
    ]
    # Root redirects must match every published leaf variant, including API
    # and runtime independently. No inference from a present-link count.
    for module, variants in list(contract.items()):
        if module == ROOT:
            continue
        for leaf in variants:
            contract[ROOT].append({"name": leaf["name"], "attributes": leaf["attributes"],
                                   "available-at": {"url": module_url(module), **coordinate(module)}})
    for module in ("g0-desktop-runtime", "g0-web-assets"):
        contract[module] = [
            variant(f"{kind.lower()}Elements",
                    {"org.gradle.category": "library", "org.gradle.dependency.bundling": "external",
                     "org.gradle.libraryelements": "jar", "org.gradle.usage": f"java-{kind.lower()}"},
                    [single_file(module, module, "jar")],
                    () if kind == "Api" else ("kotlin-stdlib",))
            for kind in ("Api", "Runtime")
        ]
    return {module: {v["name"]: v for v in variants} for module, variants in contract.items()}


def unique_object(pairs):
    result = {}
    for k, v in pairs:
        require(k not in result, f"duplicate metadata key: {k}")
        result[k] = v
    return result


def verify(repo):
    group = (repo / GROUP).resolve()
    require(group.is_dir(), "missing fixture Maven group")
    expected = graph_contract()
    modules = sorted(group.glob(f"*/{VERSION}/*.module"))
    expected_paths = {group / m / VERSION / f"{m}-{VERSION}.module" for m in expected}
    require(set(modules) == expected_paths, "incomplete or foreign module metadata set")
    files, redirects = set(), set()
    for path in modules:
        require(path.is_file() and not path.is_symlink(), "non-regular module metadata")
        metadata = json.loads(path.read_text(), object_pairs_hook=unique_object)
        require(next(iter(metadata), None) == "formatVersion" and
                metadata["formatVersion"] == "1.1", "invalid Gradle metadata format/order")
        module = path.parent.parent.name
        leaf = module.startswith(ROOT + "-")
        component = coordinate(ROOT if leaf else module)
        if leaf:
            component["url"] = module_url(ROOT)
        component["attributes"] = {"org.gradle.status": "release"}
        require(metadata.get("component") == component, f"component identity mismatch: {module}")
        pom = path.with_suffix(".pom")
        require(pom.is_file() and not pom.is_symlink(), "missing or non-regular POM")
        data = ET.parse(pom).getroot()
        require(data.findtext("m:artifactId", namespaces=NS) == module and
                data.findtext("m:groupId", namespaces=NS) == GROUP_ID and
                data.findtext("m:version", namespaces=NS) == VERSION, "POM coordinate mismatch")
        require(data.findtext("m:packaging", default="jar", namespaces=NS) == PACKAGING[module],
                f"POM packaging mismatch: {module}")
        variants = metadata.get("variants", [])
        names = [v.get("name") for v in variants]
        require(len(names) == len(set(names)) and set(names) == set(expected[module]),
                f"variant set mismatch: {module}")
        for actual in variants:
            want = expected[module][actual["name"]]
            require(actual.get("attributes") == want["attributes"],
                    f"variant attributes mismatch: {module}/{actual['name']}")
            if "available-at" in want:
                require(actual.get("available-at") == want["available-at"] and
                        set(actual) == {"name", "attributes", "available-at"},
                        f"redirect contract mismatch: {actual['name']}")
                redirects.add((module, want["available-at"]["module"]))
                continue
            allowed = {"name", "attributes", "files"}
            if want["dependencies"]:
                allowed.add("dependencies")
            require(set(actual) == allowed and actual.get("dependencies", []) == want["dependencies"],
                    f"variant fields/dependencies mismatch: {module}/{actual['name']}")
            records = actual["files"]
            require(isinstance(records, list) and len(records) == len(want["files"]),
                    f"file reference count mismatch: {module}/{actual['name']}")
            refs = [(r.get("name"), r.get("url")) for r in records]
            require(len(refs) == len(set(refs)) and set(refs) ==
                    {(r["name"], r["url"]) for r in want["files"]},
                    f"file reference identity mismatch: {module}/{actual['name']}")
            for record in records:
                require(set(record) <= {"name", "url", "size", *ALGORITHMS} and
                        {"md5", "sha1", "size"} <= set(record), "missing/unknown file digest fields")
                file = path.parent / record["url"]
                require(file.is_file() and not file.is_symlink(), "published file missing")
                payload = file.read_bytes()
                require(len(payload) == record["size"], f"size mismatch: {file.name}")
                for algorithm in ALGORITHMS:
                    if algorithm in record:
                        require(hashlib.new(algorithm, payload).hexdigest() == record[algorithm],
                                f"{algorithm} mismatch: {file.name}")
                files.add(file)
    print(f"PASS: {len(modules)} module/POM pairs, {len(redirects)} distinct redirects, {len(files)} declared file records")
    for file in sorted(files):
        print(f"{hashlib.sha256(file.read_bytes()).hexdigest()}  {file.relative_to(group)}")
    return modules, files


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repo", type=Path)
    verify(parser.parse_args().repo)
