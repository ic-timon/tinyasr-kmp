#!/usr/bin/env python3
"""Verify the actual local Maven publication metadata and artifact hashes."""
import argparse
import hashlib
import json
import xml.etree.ElementTree as ET
from pathlib import Path

GROUP = Path("org/tinyasr/g0spike")
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
ALGORITHMS = ("md5", "sha1", "sha256", "sha512")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def verify(repo):
    group = (repo / GROUP).resolve()
    require(group.is_dir(), "missing fixture Maven group")
    modules = sorted(group.glob("*/0.0.1/*.module"))
    require(modules, "no metadata published")
    files = set()
    redirects = set()
    for path in modules:
        metadata = json.loads(path.read_text())
        module = path.parent.parent.name
        component = metadata["component"]
        if "url" in component:
            parent = (path.parent / component["url"]).resolve()
            require(parent.is_relative_to(group) and parent.is_file(), "leaf component parent missing")
            parent_component = json.loads(parent.read_text())["component"]
            require(all(parent_component[k] == component[k] for k in ("module", "group", "version")),
                    "leaf component parent identity mismatch")
        else:
            require(component["module"] == module, "module coordinate mismatch")
        require(metadata["component"]["group"] == "org.tinyasr.g0spike", "group mismatch")
        require(metadata["component"]["version"] == "0.0.1", "version mismatch")
        pom = path.with_suffix(".pom")
        data = ET.parse(pom).getroot()
        require(data.findtext("m:artifactId", namespaces=NS) == module and
                data.findtext("m:groupId", namespaces=NS) == "org.tinyasr.g0spike" and
                data.findtext("m:version", namespaces=NS) == "0.0.1", "POM coordinate mismatch")
        if module == "g0-bridge-android":
            require(data.findtext("m:packaging", namespaces=NS) == "aar", "Android POM packaging is not aar")
        for variant in metadata["variants"]:
            link = variant.get("available-at")
            if link:
                dest = (path.parent / link["url"]).resolve()
                require(dest.is_relative_to(group) and dest.is_file(), "unresolved metadata redirect")
                leaf = json.loads(dest.read_text())["component"]
                require(dest.parent.parent.name == link["module"] and
                        leaf["group"] == link["group"] and leaf["version"] == link["version"],
                        "redirect coordinate mismatch")
                require("url" in leaf and (dest.parent / leaf["url"]).resolve() == path.resolve(),
                        "redirect lacks expected root backlink")
                redirects.add((module, link["module"]))
            for record in variant.get("files", []):
                file = (path.parent / record["url"]).resolve()
                require(file.is_relative_to(group) and file.is_file(), "published file missing")
                payload = file.read_bytes()
                require(len(payload) == record["size"], f"size mismatch: {file.name}")
                algorithms = [a for a in ALGORITHMS if a in record]
                require(algorithms, f"no declared digest: {file.name}")
                for a in algorithms:
                    require(hashlib.new(a, payload).hexdigest() == record[a], f"{a} mismatch: {file.name}")
                files.add(file)
    print(f"PASS: {len(modules)} module/POM pairs, {len(redirects)} distinct redirects, {len(files)} declared file records")
    for file in sorted(files):
        print(f"{hashlib.sha256(file.read_bytes()).hexdigest()}  {file.relative_to(group)}")
    return modules, files


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repo", type=Path)
    verify(parser.parse_args().repo)
