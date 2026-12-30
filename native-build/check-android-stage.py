#!/usr/bin/env python3
"""Actual local publication negative controls. Never edit the input repo/build."""
import argparse
import json
import shutil
import subprocess
import sys
from pathlib import Path

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--repo",required=True,type=Path)
p.add_argument("--build-dir",required=True,type=Path)
p.add_argument("--output",required=True,type=Path)
p.add_argument("--group",required=True)
p.add_argument("--version",required=True)
args=p.parse_args()
args.output.mkdir()
group=Path(*args.group.split("."))
stem="tinyasr-kmp-"+args.version
android_stem="tinyasr-kmp-android-"+args.version
root_path=group/"tinyasr-kmp"/args.version/(stem+".module")
leaf_path=group/"tinyasr-kmp-android"/args.version/(android_stem+".module")
pom_path=leaf_path.with_suffix(".pom")

def mutate_json(path, change):
    data=json.loads(path.read_bytes()); change(data)
    path.write_text(json.dumps(data))

def drop_variants(data):
    data["variants"]=[v for v in data["variants"] if not v["name"].startswith("android")]

def drop_one(data):
    data["variants"]=[v for v in data["variants"] if v["name"]!="androidApiElements-published"]

def wrong_target(data):
    next(v for v in data["variants"] if v["name"]=="androidRuntimeElements-published")["available-at"]["module"]="tinyasr-kmp-jvm"

def wrong_digest(data):
    data["variants"][0]["files"][0]["sha1"]="0"*40

def duplicate_key(path):
    data=path.read_text(); path.write_text(data.replace('"formatVersion": "1.1"', '"formatVersion": "1.1", "formatVersion": "1.1"',1))

def wrong_pom(path):
    path.write_text(path.read_text().replace("<packaging>aar</packaging>","<packaging>jar</packaging>"))

def negative(name,change,expected):
    source=args.output/(name+"-source")
    shutil.copytree(args.repo,source)
    change(source)
    destination=args.output/(name+"-out")
    cmd=[sys.executable,Path(__file__).with_name("android-package.py"),"stage","--repo",source,"--build-dir",args.build_dir,
        "--output",destination,"--group",args.group,"--version",args.version]
    result=subprocess.run(cmd,capture_output=True,text=True)
    assert result.returncode!=0 and not destination.exists() and not destination.is_symlink(), name
    assert expected in result.stderr,(name,result.stderr)
    print(name,"PASS",result.stderr.strip())

negative("missing-both",lambda s:mutate_json(s/root_path,drop_variants),"missing/duplicate variant")
negative("missing-one",lambda s:mutate_json(s/root_path,drop_one),"missing/duplicate variant")
negative("wrong-redirect",lambda s:mutate_json(s/root_path,wrong_target),"bad redirect")
negative("duplicate-key",lambda s:duplicate_key(s/leaf_path),"duplicate JSON key")
negative("wrong-digest",lambda s:mutate_json(s/leaf_path,wrong_digest),"metadata payload size/digest mismatch")
negative("wrong-pom",lambda s:wrong_pom(s/pom_path),"POM coordinate/packaging mismatch")
negative("duplicate-pom",lambda s:(s/pom_path).write_text((s/pom_path).read_text().replace("<packaging>aar</packaging>","<packaging>aar</packaging><packaging>jar</packaging>")),"duplicate POM field")
negative("signature",lambda s:(s/leaf_path.with_suffix(".aar.asc")).write_text("not a signature"),"signed publication input")
negative("unexpected-module",lambda s:(s/group/"foreign").mkdir(),"foreign/omitted module")
print("PASS nine actual malformed-input stages left no final destination")
