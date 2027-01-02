#!/usr/bin/env python3
"""Check exact Toolchain-generated local root publication; no metadata rewrite."""
import argparse, hashlib, importlib.util, json, pathlib, shutil, sys, xml.etree.ElementTree as ET, zipfile
ROOT=pathlib.Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
sys.path.insert(0,str(ROOT/"ci"))
from validate import JAR,RESOURCES,NATIVE,inspect_jar
GROUP="top.aporia.tinyasr"
V="0.1.0-alpha.1"
BASE="tinyasr-kmp"
NAMES=(BASE,BASE+"-jvm",BASE+"-macosarm64")
PACKAGE="top.aporia.tinyasr"
CLASS_PREFIX=PACKAGE.replace(".","/")+"/"
def require(ok,why):
    if not ok:raise ValueError(why)
def digest(p,algo="sha256"):
    require(p.is_file() and not p.is_symlink(),"ordinary file required")
    with p.open("rb") as f:return hashlib.file_digest(f,algo).hexdigest()
def verify_sources(path,source,platform):
    fragments={"commonMain":"src"}
    if platform:fragments[platform+"Main"]="src@"+platform
    expected={prefix+"/"+f.relative_to(source/fragment).as_posix():f.read_bytes()
              for prefix,fragment in fragments.items() for f in (source/fragment).rglob("*.kt")}
    require(bool(expected),"missing projection source files")
    with zipfile.ZipFile(path) as z:
        entries=z.infolist()
        require(len(entries)==len({entry.filename for entry in entries}),"duplicate source JAR entry")
        dirs={"/".join(name.split("/")[:index])+"/" for name in expected
              for index in range(1,len(name.split("/")))}|{"META-INF/"}
        names=[]
        for entry in entries:
            name=entry.filename
            if entry.is_dir():
                require(name in dirs and entry.file_size==0,"unexpected source JAR directory")
            elif name=="META-INF/MANIFEST.MF":
                require(entry.file_size==25 and z.read(entry)==b"Manifest-Version: 1.0\r\n\r\n",
                        "unexpected source JAR manifest")
            else:names.append(name)
        require(set(names)==expected.keys(),"unexpected source JAR entries")
        require(all(z.read(name)==body for name,body in expected.items()),"source JAR bytes differ")
    return len(expected)

def verify_publication_variants(group):
    # Match the exact actual Toolchain 0.15.0 shape; a valid digest alone
    # does not prove that a runtime or source classifier is correctly bound.
    metadata={}
    for module in NAMES:
        stem=module+"-"+V
        rows=json.loads((group/module/V/(stem+".module")).read_text())["variants"]
        require(len(rows)==len({row["name"] for row in rows}),"duplicate publication variant")
        metadata[module]={row["name"]:row for row in rows}
    def attrs(platform,usage,doc=False):
        row={"org.gradle.category":"documentation" if doc else "library",
             "org.gradle.jvm.environment":"standard-jvm" if platform=="jvm" else "non-jvm",
             "org.jetbrains.kotlin.platform.type":platform,"org.gradle.usage":usage}
        if doc:row.update({"org.gradle.dependency.bundling":"external","org.gradle.docstype":"sources"})
        if platform=="jvm":row["org.gradle.libraryelements"]="jar"
        if platform=="native":
            row["org.jetbrains.kotlin.native.target"]="macos_arm64"
            if not doc:row["artifactType"]="org.jetbrains.kotlin.klib"
        return row
    bindings={
        "metadataApiElements":(BASE,attrs("common","kotlin-metadata"),[".jar"]),
        "metadataSourcesElements":(BASE,attrs("common","kotlin-runtime",True),["-sources.jar"]),
        "jvmApiElements-published":(NAMES[1],attrs("jvm","java-api"),[".jar"]),
        "jvmRuntimeElements-published":(NAMES[1],attrs("jvm","java-runtime"),[".jar"]),
        "jvmSourcesElements-published":(NAMES[1],attrs("jvm","java-runtime",True),["-sources.jar"]),
        "macosArm64ApiElements-published":(NAMES[2],attrs("native","kotlin-api"),[".klib","-cinterop-tinyasr.klib"]),
        "macosArm64SourcesElements-published":(NAMES[2],attrs("native","kotlin-runtime",True),["-sources.jar"]),
    }
    for name,(module,attributes,suffixes) in bindings.items():
        concrete=metadata[module].get(name)
        require(concrete is not None and concrete.get("attributes")==attributes and
                "available-at" not in concrete,"wrong concrete variant attributes or target")
        names=[row["url"] for row in concrete.get("files",[])]
        require(sorted(names)==sorted(module+"-"+V+suffix for suffix in suffixes),"wrong variant classifier binding")
        if module!=BASE:
            redirect=metadata[BASE].get(name)
            require(redirect is not None and redirect.get("attributes")==attributes and not redirect.get("files") and
                    redirect.get("available-at")=={"group":GROUP,"module":module,"version":V,
                        "url":f"../../{module}/{V}/{module}-{V}.module"},"wrong source/runtime redirect identity")

def verify(repo,build,out,publication_source=None):
    group=repo/"top/aporia/tinyasr"
    require({p.name for p in group.iterdir()}==set(NAMES),"wrong module graph")
    expected_variants=({"metadataApiElements","jvmApiElements-published","jvmRuntimeElements-published","macosArm64ApiElements-published"},{"jvmApiElements-published","jvmRuntimeElements-published"},{"macosArm64ApiElements-published"})
    expected_files=[{BASE+"-"+V+".jar"},{NAMES[1]+"-"+V+".jar"},{NAMES[2]+"-"+V+".klib",NAMES[2]+"-"+V+"-cinterop-tinyasr.klib"}]
    if publication_source is not None:
        verify_publication_variants(group)
        extra_variants=({"metadataSourcesElements","jvmSourcesElements-published","macosArm64SourcesElements-published"},
                        {"jvmSourcesElements-published"},{"macosArm64SourcesElements-published"})
        for index,(variants,files) in enumerate(zip(expected_variants,expected_files)):
            variants.update(extra_variants[index]);files.add(NAMES[index]+"-"+V+"-sources.jar")
    source_counts={};docs={}
    for name,variants,files in zip(NAMES,expected_variants,expected_files):
        d=group/name/V;stem=name+"-"+V
        require({p.name for p in (group/name).iterdir()}=={V,"maven-metadata-local.xml"},"wrong version")
        extra={stem+"-kotlin-tooling-metadata.json"} if name==BASE else {stem+"-javadoc.jar"}
        require({p.name for p in d.iterdir()}==files|extra|{stem+".module",stem+".pom","_remote.repositories"},"unexpected publication files")
        g=json.loads((d/(stem+".module")).read_text())
        require(all(g["component"][x]==y for x,y in (("group",GROUP),("module",BASE),("version",V))),"wrong component")
        require(g["component"].get("url")== (None if name==BASE else f"../../{BASE}/{V}/{BASE}-{V}.module"),"wrong component URL")
        require({v["name"] for v in g["variants"]}==variants and len(g["variants"])==len(variants),"wrong variants")
        found=set()
        for v in g["variants"]:
            if "available-at" in v:
                leaf=NAMES[1] if v["name"].startswith("jvm") else NAMES[2]
                require(name==BASE and v["available-at"]=={"url":f"../../{leaf}/{V}/{leaf}-{V}.module","group":GROUP,"module":leaf,"version":V},"wrong redirect")
            for f in v.get("files",[]):
                require(f["url"] in files,"unexpected file")
                path=d/f["url"];found.add(f["url"])
                require(path.stat().st_size==f["size"] and digest(path,"sha1")==f["sha1"] and digest(path,"md5")==f["md5"],"wrong GMM byte identity")
        require(found==files,"missing artifact")
        pom=ET.parse(d/(stem+".pom"));ns={"m":"http://maven.apache.org/POM/4.0.0"}
        require([pom.findtext("m:"+t,namespaces=ns) for t in ("groupId","artifactId","version")]==[GROUP,name,V],"wrong POM identity")
        if publication_source is not None:
            def field(path):return pom.findtext("/".join("m:"+x for x in path.split("/")),namespaces=ns)
            url="https://github.com/ic-timon/tinyasr-kmp"
            expected={"name":"TinyASR KMP","description":"Kotlin Multiplatform SDK for offline TinyASR speech recognition.",
                "url":url,"developers/developer/id":"ic-timon","developers/developer/name":"ic-timon",
                "developers/developer/url":"https://github.com/ic-timon",
                "licenses/license/name":"Apache License, Version 2.0",
                "licenses/license/url":"https://www.apache.org/licenses/LICENSE-2.0",
                "scm/url":url,"scm/connection":"scm:git:"+url,"scm/developerConnection":"scm:git:"+url}
            require(all(field(key)==value for key,value in expected.items()) and
                    field("developers/developer/email") is None,"wrong publication metadata")
            source_counts[name]=verify_sources(d/(stem+"-sources.jar"),publication_source/"tinyasr-kmp",
                {BASE:None,NAMES[1]:"jvm",NAMES[2]:"macosArm64"}[name])
            if name!=BASE:
                with zipfile.ZipFile(d/(stem+"-javadoc.jar")) as z:
                    require(set(z.namelist())=={"META-INF/MANIFEST.MF","README.md"} and
                            z.read("README.md")==b"# Empty Javadoc JAR\n\nJavadocs are not available for this module at the moment.",
                            "unexpected documentation classifier")
                docs[name]="Toolchain placeholder only"
            else:docs[name]="absent"
    j=group/NAMES[1]/V/(NAMES[1]+"-"+V+".jar")
    require(digest(j)==digest(build/JAR),"JVM differs from registered build")
    checked=inspect_jar(j,build/RESOURCES,build/NATIVE)
    spec=importlib.util.spec_from_file_location("native",ROOT/"spikes/g2-07-public-native/stage-native.py")
    n=importlib.util.module_from_spec(spec);spec.loader.exec_module(n)
    main=group/NAMES[2]/V/(NAMES[2]+"-"+V+".klib")
    interop=group/NAMES[2]/V/(NAMES[2]+"-"+V+"-cinterop-tinyasr.klib")
    require(digest(main)==digest(build/"tasks/_tinyasr-kmp_compileMacosArm64Release/tinyasr-kmp.klib") and digest(interop)==digest(build/"generated/tinyasr-kmp/macosArm64/cinterop/top.aporia.tinyasr_tinyasr-kmp-cinterop-tinyasr.klib"),"Native differs from build")
    m,i=n.inspect(main,False),n.inspect(interop,True)
    require(m["unique_name"]==r"top.aporia.tinyasr\:tinyasr-kmp" and i["unique_name"]==r"top.aporia.tinyasr\:tinyasr-kmp-cinterop-tinyasr" and i["unique_name"] in m["depends"].split(),"wrong Native identity")
    common=group/BASE/V/(BASE+"-"+V+".jar")
    with zipfile.ZipFile(common) as z:require("META-INF/kotlin-project-structure-metadata.json" in z.namelist(),"missing common metadata")
    with zipfile.ZipFile(j) as z:
        classes={x for x in z.namelist() if x.endswith(".class")}
        require({CLASS_PREFIX+"TinyAsr.class",CLASS_PREFIX+"internal/jni/JniBindings.class"}<=classes
                and all(x.startswith(CLASS_PREFIX) for x in classes),"wrong Kotlin JVM package")
    for p in (main,interop,common):
        with zipfile.ZipFile(p) as z:
            packages={part for x in z.namelist() for part in x.split("/") if part.startswith("package_")}
            required=PACKAGE+".internal.capi" if p==interop else PACKAGE
            require("package_"+required in packages and all(x=="package_"+PACKAGE or x.startswith("package_"+PACKAGE+".") for x in packages),"wrong Native/common Kotlin package")
    for p in (j,main,interop,common):
        with zipfile.ZipFile(p) as z:
            require(not any("top/aporia/tinyasr/audio/" in x or "package_"+PACKAGE+".audio" in x or x.startswith("tinyasr/audio/") or x.endswith((".tzf",".onnx",".tpar",".gz",".bin")) for x in z.namelist()),"unexpected models/audio payload")
    require(not out.exists() and out.resolve().is_relative_to(pathlib.Path("/tmp").resolve()),"new private evidence required")
    out.mkdir(mode=0o700)
    for name in ("LICENSE","NOTICE","docs/third-party/NOTICE.md","docs/third-party/licenses/tinyasr-source-Apache-2.0.txt"):
        dest=out/name;dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(ROOT/name,dest)
    files={str(p.relative_to(repo)):{"size":p.stat().st_size,"sha256":digest(p)} for p in sorted(group.rglob("*")) if p.is_file() and p.name not in ("_remote.repositories","maven-metadata-local.xml")}
    notices={str(p.relative_to(out)):digest(p) for p in sorted(out.rglob("*")) if p.is_file()}
    receipt={"coordinate":GROUP+":"+BASE+":"+V,"scope":"local Mac ARM64 core only, not release","upstream":json.loads((ROOT/"upstream.lock").read_text())["source"]["commit"],"abi":10,"jvm":checked,"files":files,"notices":notices}
    if publication_source is not None:
        receipt["scope"]="local Mac ARM64 unsigned publication-shape experiment, not release"
        receipt["sourceClassifiers"]=source_counts
        receipt["documentationClassifiers"]=docs
        (out/"SHA256SUMS").write_text("".join(f"{identity['sha256']}  {name}\n" for name,identity in sorted(files.items())))
    (out/"inventory.json").write_text(json.dumps(receipt,indent=2,sort_keys=True)+"\n")
if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("repo","build","output"):p.add_argument("--"+name,type=pathlib.Path,required=True)
    p.add_argument("--publication-source",type=pathlib.Path)
    a=p.parse_args();verify(a.repo,a.build,a.output,a.publication_source)
