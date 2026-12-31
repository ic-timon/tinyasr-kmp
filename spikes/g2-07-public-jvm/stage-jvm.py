#!/usr/bin/env python3
"""Stage a verified local JVM JAR only, not an SDK/KMP publication."""
import argparse
import shutil
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "ci"))
from validate import JAR, NATIVE, RESOURCES, inspect_jar  # noqa: E402

POM = """<project><modelVersion>4.0.0</modelVersion>
<groupId>org.tinyasr.g2check</groupId><artifactId>tinyasr-kmp-jvm</artifactId>
<version>0.0.1-g2-07</version><packaging>jar</packaging><dependencies>
<dependency><groupId>org.jetbrains.kotlinx</groupId><artifactId>kotlinx-coroutines-core-jvm</artifactId><version>1.10.2</version></dependency>
<dependency><groupId>org.jetbrains.kotlinx</groupId><artifactId>kotlinx-serialization-json-jvm</artifactId><version>1.11.0</version></dependency>
</dependencies></project>
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-dir", type=Path, required=True)
    parser.add_argument("--repo", type=Path, required=True,
                        help="new dedicated scratch repository; must not exist")
    args = parser.parse_args()
    build = args.build_dir.resolve(strict=True)
    repo = args.repo.absolute()
    if repo.exists() or repo.is_symlink():
        parser.error("scratch repository must not exist")
    checked = inspect_jar(build / JAR, build / RESOURCES, build / NATIVE)
    repo.mkdir(mode=0o700)
    coordinate = repo / "org/tinyasr/g2check/tinyasr-kmp-jvm/0.0.1-g2-07"
    coordinate.mkdir(parents=True)
    basename = "tinyasr-kmp-jvm-0.0.1-g2-07"
    shutil.copyfile(build / JAR, coordinate / (basename + ".jar"))
    (coordinate / (basename + ".pom")).write_text(POM, encoding="utf-8")
    print("Verified local JVM locator only:", checked)


if __name__ == "__main__":
    main()
