#!/usr/bin/env python3
"""Pinned Kotlin2.5 test friend compiler, not the library build or public API."""
import argparse
import hashlib
import os
import subprocess
import zipfile
from pathlib import Path

EXPECTED_AAR="ba89bba861bc3855b708d25c505b3d07db3aa619c87e4ece456d4beee8f452e2"
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--aar",required=True,type=Path)
p.add_argument("--expected-aar-sha",default=EXPECTED_AAR)
p.add_argument("--maven-cache",required=True,type=Path)
p.add_argument("--android-jar",required=True,type=Path)
p.add_argument("--java",required=True,type=Path)
p.add_argument("--output",required=True,type=Path)
args=p.parse_args()
assert hashlib.sha256(args.aar.read_bytes()).hexdigest()==args.expected_aar_sha,"wrong reviewed AAR"
args.output.mkdir()
friend=args.output/"android-friend.jar"; harness=args.output/"runtime-harness.jar"
with zipfile.ZipFile(args.aar) as z:
    assert len(z.namelist())==len(set(z.namelist()))
    friend.write_bytes(z.read("libs/tinyasr-kmp-jvm.jar"))
def jar(group,name,version):
    path=args.maven_cache.joinpath(*group.split("."),name,version,f"{name}-{version}.jar")
    assert path.is_file(),path
    return str(path)
compiler=[jar("org.jetbrains.kotlin","kotlin-compiler-embeddable","2.5.0"),
          jar("org.jetbrains.kotlin","kotlin-build-tools-api","2.5.0"),
          jar("org.jetbrains.kotlin","kotlin-stdlib","2.5.0"),
          jar("org.jetbrains.kotlin","kotlin-reflect","1.6.10"),
          jar("org.jetbrains.kotlin","kotlin-daemon-embeddable","2.5.0"),
          jar("org.jetbrains.kotlinx","kotlinx-coroutines-core-jvm","1.8.0"),
          jar("org.jetbrains","annotations","13.0")]
libs=[str(friend),str(args.android_jar),
      jar("org.jetbrains.kotlin","kotlin-stdlib","2.5.0"),
      jar("org.jetbrains.kotlinx","kotlinx-coroutines-core-jvm","1.10.2"),
      jar("org.jetbrains.kotlinx","kotlinx-serialization-json-jvm","1.11.0"),
      jar("org.jetbrains.kotlinx","kotlinx-serialization-core-jvm","1.11.0")]
main=[str(args.java),"-cp",os.pathsep.join(compiler),"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
      "-no-stdlib","-no-reflect","-jvm-target","21","-classpath",os.pathsep.join(libs)]
source=Path(__file__).parent/"harness/RuntimeActivity.kt"
negative=subprocess.run([*main,"-d",str(args.output/"ordinary.jar"),str(source)],capture_output=True,text=True)
(args.output/"no-friend.log").write_text(negative.stdout+negative.stderr)
assert negative.returncode!=0 and "cannot access" in negative.stderr.lower() and "internal" in negative.stderr
subprocess.run([*main,"-Xfriend-paths="+str(friend),"-d",str(harness),str(source)],check=True)
print("Exact AAR friend SHA",hashlib.sha256(friend.read_bytes()).hexdigest())
print("Harness JAR SHA",hashlib.sha256(harness.read_bytes()).hexdigest())
