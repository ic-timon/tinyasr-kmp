#!/usr/bin/env python3
"""Actual local publication negative controls. Never edit the input repo/build."""
import argparse
import json
import re
import shutil
import subprocess
import sys
import tempfile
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
root_pom=root_path.with_suffix(".pom")
MARKER="<!-- do_not_remove: published-with-gradle-metadata -->"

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

def replace(path, old, new):
    text=path.read_text()
    assert old in text, (path,old)
    path.write_text(text.replace(old,new,1))

def prefix_pom(path, all_elements):
    text=path.read_text()
    namespace='xmlns:m="http://maven.apache.org/POM/4.0.0"'
    if all_elements:
        text=re.sub(r"<(/?)([A-Za-z][A-Za-z0-9]*)",r"<\1m:\2",text)
        text=text.replace("<m:project ","<m:project "+namespace+" ",1)
    else:
        text=text.replace("<groupId>","<m:groupId "+namespace+">",1).replace("</groupId>","</m:groupId>",1)
    path.write_text(text)

def add_qualifier(path, qualifier):
    replace(path,"</dependency>",qualifier+"</dependency>")

def negative(name,change,expected):
    destination=args.output/(name+"-out")
    with tempfile.TemporaryDirectory(prefix=name+"-",dir=args.output) as td:
        source=Path(td)/"repo"
        shutil.copytree(args.repo,source)
        change(source)
        cmd=[sys.executable,Path(__file__).with_name("android-package.py"),"stage","--repo",source,"--build-dir",args.build_dir,
            "--output",destination,"--group",args.group,"--version",args.version]
        result=subprocess.run(cmd,capture_output=True,text=True)
        assert result.returncode!=0 and not destination.exists() and not destination.is_symlink(), name
        assert expected in result.stderr,(name,result.stderr)
        (args.output/(name+".log")).write_text(result.stdout+result.stderr)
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
negative("missing-root-marker",lambda s:replace(s/root_pom,MARKER,""),"missing/duplicate Gradle metadata marker")
negative("marker-as-text",lambda s:replace(s/root_pom,MARKER,"do_not_remove: published-with-gradle-metadata"),"missing/duplicate Gradle metadata marker")
negative("marker-nested",lambda s:replace(s/root_pom,MARKER,"") or replace(s/root_pom,"<licenses>","<licenses>"+MARKER),"invalid Gradle metadata marker comment")
negative("forged-marker",lambda s:replace(s/root_pom,MARKER,"<!-- prefix do_not_remove: published-with-gradle-metadata suffix -->"),"missing/duplicate Gradle metadata marker")
negative("optional-exclusions",lambda s:add_qualifier(s/pom_path,"<optional>true</optional><exclusions><exclusion><groupId>org.jetbrains.kotlin</groupId><artifactId>kotlin-stdlib</artifactId></exclusion></exclusions>"),"unexpected POM field or namespace")
for name,qualifier in (
    ("optional","<optional>true</optional>"),
    ("exclusions","<exclusions><exclusion><groupId>org.jetbrains.kotlin</groupId><artifactId>kotlin-stdlib</artifactId></exclusion></exclusions>"),
    ("type","<type>test-jar</type>"),
    ("classifier","<classifier>sources</classifier>"),
    ("duplicate-scope","<scope>compile</scope>"),
    ("system-path","<systemPath>/tmp/foreign.jar</systemPath>"),
):
    negative(name,lambda s,q=qualifier:add_qualifier(s/pom_path,q),"duplicate POM field" if name=="duplicate-scope" else "unexpected POM field or namespace")
negative("changed-scope",lambda s:replace(s/pom_path,"<scope>runtime</scope>","<scope>provided</scope>"),"POM dependency mismatch")
negative("root-wrong-dependency",lambda s:replace(s/root_pom,"<artifactId>tinyasr-kmp-jvm</artifactId>","<artifactId>tinyasr-kmp-android</artifactId>"),"POM dependency mismatch")
negative("root-extra-parent",lambda s:replace(s/root_pom,"<modelVersion>","<parent><groupId>foreign</groupId><artifactId>foreign</artifactId><version>1</version></parent><modelVersion>"),"unexpected POM field or namespace")
negative("wrong-license",lambda s:replace(s/root_pom,"Apache License, Version 2.0","Other"),"wrong POM license")
for module in ("jvm","macosarm64","wasm-js"):
    path=group/("tinyasr-kmp-"+module)/args.version/("tinyasr-kmp-"+module+"-"+args.version+".pom")
    negative("wrong-"+module+"-dependency",lambda s,p=path:replace(s/p,"<version>1.11.0</version>","<version>1.0.0</version>"),"POM dependency mismatch")
negative("prefixed-root",lambda s:prefix_pom(s/root_pom,True),"unsupported prefixed POM element in pinned Gradle format")
negative("prefixed-nested",lambda s:prefix_pom(s/pom_path,False),"unsupported prefixed POM element in pinned Gradle format")
print("PASS all actual malformed or unsupported-format input stages left no final destination")
