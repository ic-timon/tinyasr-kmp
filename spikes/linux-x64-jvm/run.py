#!/usr/bin/env python3
"""Ephemeral Linux candidates only; no trusted archive record or release."""
import gzip
import hashlib
import json
import os
import platform
import re
import shutil
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "native-build"))
import build as b
sys.path.insert(0, str(ROOT / "ci"))
import validate as ci
TARGETS = {
    "x64": ("x86_64", "x86_64-unknown-linux-gnu", "Advanced Micro Devices X86-64", 183, "ld-linux-x86-64.so.2"),
    "arm64": ("aarch64", "aarch64-unknown-linux-gnu", "AArch64", 62, "ld-linux-aarch64.so.1"),
}
COORD = "org.tinyasr.linuxcheck:tinyasr-kmp:0.0.1-development"
METHODS = "version openModel modelLangCount modelLang modelChunkMs openLid createSessionWithContext push fileNext finish detect closeHandle".split()


def run(*args, cwd=None, env=None, capture=False):
    return b.run(args, cwd=cwd, env=env, capture=capture)


def build_native(work, checkout, arch):
    _, target, machine, _, loader = TARGETS[arch]
    lock = ci.UPSTREAM
    require = b.require
    rust, lexical, rustver, cargover = b.rust_toolchain(ci.LOCK)
    require("host: " + target in rustver, "wrong Rust host")
    require(run("git", "-C", checkout, "rev-parse", "HEAD", capture=True) == lock["source"]["commit"], "source commit")
    require(run("git", "-C", checkout, "rev-parse", "HEAD^{tree}", capture=True) == lock["source"]["tree"], "source tree")
    source = work / "pinned"
    source.mkdir()
    for name, expected in b.source_manifest(lock).items():
        if name == "Cargo.lock":
            continue
        original = checkout / name
        require(original.is_file() and not original.is_symlink(), "source path")
        dest = source / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(original, dest)
        require(b.identity(dest) == expected, "source byte mismatch")
    b.reject_ambient_cargo_config(source)
    flags = [x.format(source=source, work=work, rust_lexical=lexical, rust_dir=rust) for x in b.RUST_FLAGS]
    env = b.build_env(rust, work, flags + ["-C", "relocation-model=pic"])
    run(rust / "bin/cargo", "generate-lockfile", "--offline", cwd=source, env=env)
    b.verify_source(source, lock)
    run(rust / "bin/cargo", *b.CARGO_ARGS, "--target", target, cwd=source, env=env)
    archive = work / "target" / target / "release/libtinyasr.a"
    require(archive.is_file(), "missing static archive")
    nm = run("nm", "-g", "--defined-only", archive, capture=True)
    exports = {line.split()[-1] for line in nm.splitlines() if len(line.split()) >= 3 and line.split()[-1].startswith(("tinyasr_", "tinylid_"))}
    require(exports == b.EXPORTS, "C ABI export mismatch")
    archive_sha = b.digest(archive)
    java = Path(os.environ["JAVA_HOME"])
    names = {"Java_top_aporia_tinyasr_internal_jni_JniBindings_" + x for x in METHODS}
    exportmap = work / "exports.map"
    exportmap.write_text("{ global: " + "; ".join(sorted(names)) + "; local: *; };\n")
    lib = work / "libtinyasr-jni.so"
    bridge = ROOT / "native-build/jni/bridge.c"
    require(b.digest(archive) == archive_sha, "archive mutated")
    run("cc", "-std=c11", "-O2", "-Wall", "-Wextra", "-Werror", "-fPIC", "-fvisibility=hidden",
        "-I", source/"include", "-I", java/"include", "-I", java/"include/linux", "-shared", bridge,
        "-Wl,--no-undefined", "-Wl,--whole-archive", archive, "-Wl,--no-whole-archive",
        "-Wl,--version-script="+str(exportmap), "-Wl,-soname,libtinyasr-jni.so", "-ldl", "-lpthread", "-lm", "-lrt", "-lutil", "-o", lib)
    actual = {line.split()[-1] for line in run("nm", "-D", "--defined-only", lib, capture=True).splitlines() if len(line.split()) >= 3}
    require(actual == names, "JNI export mismatch")
    header = run("readelf", "-h", lib, capture=True)
    require("ELF64" in header and machine in header and re.search(r"Type:\s+DYN", header), "wrong shared object")
    dynamic = run("readelf", "-d", lib, capture=True)
    needed = set(re.findall(r"\(NEEDED\).*?\[(.*?)\]", dynamic))
    require(needed <= {"libc.so.6", "libgcc_s.so.1", "libm.so.6", "libdl.so.2", "libpthread.so.0", "librt.so.1", loader} and
            "libc.so.6" in needed and "(RPATH)" not in dynamic and "(RUNPATH)" not in dynamic, "unexpected ELF dependencies")
    versions = run("readelf", "--version-info", lib, capture=True)
    glibc = sorted(set(re.findall(r"GLIBC_\d+(?:\.\d+)+", versions)), key=lambda x: tuple(map(int,x[6:].split("."))))
    require(bool(glibc), "missing glibc versions")
    provenance = {"source": lock["source"]["commit"], "sourceTree":lock["source"]["tree"], "target":target,
                  "rust": rustver, "cargo": cargover, "compiler":run("cc","--version",capture=True).splitlines()[0],
                  "bridge": b.digest(bridge), "archive":archive_sha, "library":b.digest(lib), "glibc":glibc,
                  "hostGlibc":run("getconf","GNU_LIBC_VERSION",capture=True), "needed":sorted(needed)}
    print("LINUX DEVELOPMENT PROVENANCE (unsigned, not attestation)", json.dumps(provenance,sort_keys=True), flush=True)
    return lib, archive_sha, b.key(provenance)


def wrapper(project):
    return project / ("kotlin.bat" if os.name == "nt" else "kotlin")


def cli(project, env, *args):
    return [str(wrapper(project)), "--shared-cache-dir="+env["KOTLIN_SHARED_CACHE_DIR"], *args]


def copy_wrapper(project):
    shutil.copy2(wrapper(ROOT), wrapper(project))


def stage(work, lib, archive_sha, key, env, arch, os_id="linux", coordinate=COORD, prototype=None):
    platform_id = os_id + "-" + arch
    group, artifact, version = coordinate.split(":")
    b.require(artifact=="tinyasr-kmp","unexpected module")
    producer = work / "producer"
    module = producer / "tinyasr-kmp"
    src = module / "src"
    src.mkdir(parents=True)
    for fragment in ("src","src@jni","src@jvm"):
        root = ROOT / "tinyasr-kmp" / fragment
        for file in root.rglob("*.kt"):
            dest = (src if fragment=="src" else module/"src@jvm") / file.relative_to(root)
            b.require(not dest.exists(), "overlapping fragment")
            dest.parent.mkdir(parents=True, exist_ok=True); shutil.copyfile(file, dest)
    if prototype:
        prototype(module)
    runtime = module / "resources@jvm/tinyasr/runtime" / platform_id
    runtime.mkdir(parents=True)
    shutil.copyfile(lib, runtime/lib.name)
    (runtime/"manifest.txt").write_text(f"format=1\nplatform={platform_id}\nabi=10\nsize={lib.stat().st_size}\nsha256={b.digest(lib)}\narchiveKey={key}\narchiveSha256={archive_sha}\n", encoding="ascii", newline="\n")
    original = (ROOT/"tinyasr-kmp/module.yaml").read_text()
    deps = original[original.index("dependencies:"):original.index("test-dependencies:")]
    java_version = "25" if prototype else "21"
    (module/"module.yaml").write_text("product:\n  type: kmp/lib\n  platforms: [jvm]\nrepositories:\n  - url: mavenLocal\n    publish: true\n"+deps+
        "settings:\n  kotlin:\n    version: 2.5.0\n  jvm:\n    jdk:\n      version: "+java_version+"\n      selectionMode: javaHome\n    release: "+java_version+"\n  publishing:\n    enabled: true\n    group: "+group+"\n    version: "+version+"\n")
    (producer/"project.yaml").write_text("modules: [tinyasr-kmp]\n")
    copy_wrapper(producer)
    run(*cli(producer,env,"publish","mavenLocal","-m","tinyasr-kmp","--build-dir="+str(work/"build")),cwd=producer,env=env)
    jar = work/"maven"/Path(*group.split("."))/(artifact+"-jvm")/version/(artifact+"-jvm-"+version+".jar")
    with zipfile.ZipFile(jar) as z:
        paths = z.namelist()
        b.require(len(paths)==len(set(paths)), "duplicate JAR paths")
        expected = "tinyasr/runtime/" + platform_id + "/"
        b.require({p for p in paths if p.startswith("tinyasr/runtime/") and not p.endswith("/")} ==
                  {expected+lib.name,expected+"manifest.txt"}, "wrong packaged JNI resources")
        b.require(z.read(expected+lib.name)==lib.read_bytes() and z.read(expected+"manifest.txt")== (runtime/"manifest.txt").read_bytes(), "bad packaged JNI bytes")
        b.require("top/aporia/tinyasr/internal/jni/JniBindings.class" in paths and "top/aporia/tinyasr/TinyAsr.class" in paths, "wrong SDK classes")
    print(os_id.upper()+" PRIVATE JAR",b.identity(jar),flush=True)
    return jar


def fixtures(work):
    root = work/"smoke"; models = root/"models-粵語🙂"
    models.mkdir(parents=True)
    lock = ci.UPSTREAM["models"]
    for name in ("en-es-it-pt.tzf.gz","silero_vad.onnx.gz"):
        entry = lock["runtime"]["models/"+name]
        target = root/name
        want = entry["hf_lfs"]
        h=hashlib.sha256(); size=0
        url=lock["repository"]+"/resolve/"+lock["revision"]+"/models/"+name
        with urllib.request.urlopen(url,timeout=60) as response, target.open("xb") as f:
            b.require(response.geturl().startswith("https://"), "insecure model redirect")
            while data:=response.read(65536):
                size+=len(data);b.require(size<=want["size"],"model too large");h.update(data);f.write(data)
        b.require(size==want["size"] and h.hexdigest()==want["sha256"],"model pin")
        pin=entry["verified_bytes"]["decoded"]
        out=models/name.removesuffix(".gz")
        with gzip.open(target,"rb") as stream,out.open("xb") as f:
            size=0
            while data:=stream.read(65536):
                size+=len(data);b.require(size<=pin["size"],"decoded too large");f.write(data)
        b.require(b.identity(out)==pin,"decoded pin")
        print("verified public model",name,want["sha256"],pin["sha256"],flush=True)
    run(sys.executable,ROOT/"tests/fixtures/prepare.py","--output",root/"pcm")
    return root


def reject_wrong_arch(work, jar, consumer, env, arch):
    # Copy only the private candidate repository. Use an inert 64-byte ELF
    # header with reversed e_machine; it cannot contain any executable code.
    repo = work/"negative-maven"
    shutil.copytree(work/"maven", repo)
    target = repo/jar.relative_to(work/"maven")
    prefix = "tinyasr/runtime/linux-"+arch+"/"
    libname, manifest = prefix+"libtinyasr-jni.so", prefix+"manifest.txt"
    with zipfile.ZipFile(jar) as z:
        content = {i.filename: z.read(i) for i in z.infolist()}
    wrong = bytearray(content[libname][:64])
    wrong[18:20] = TARGETS[arch][3].to_bytes(2,"little")
    content[libname] = bytes(wrong)
    text = content[manifest].decode("ascii")
    text = re.sub(r"(?m)^size=\d+$","size=64",text)
    text = re.sub(r"(?m)^sha256=[0-9a-f]{64}$","sha256="+hashlib.sha256(wrong).hexdigest(),text)
    content[manifest]=text.encode("ascii")
    replacement=target.with_suffix(".negative")
    with zipfile.ZipFile(replacement,"x",compression=zipfile.ZIP_DEFLATED) as z:
        for name,data in content.items(): z.writestr(name,data)
    replacement.replace(target)
    # Maintain the disposable Maven metadata so the actual runtime loader,
    # not a dependency checksum failure, must reject the artifact.
    module=target.with_suffix(".module")
    data=json.loads(module.read_text())
    matches=0
    for variant in data["variants"]:
        for entry in variant.get("files",[]):
            if entry["url"]==target.name:
                matches+=1
                entry["size"]=target.stat().st_size
                for alg in ("sha512","sha256","sha1","md5"):
                    if alg in entry:
                        with target.open("rb") as f: entry[alg]=hashlib.file_digest(f,alg).hexdigest()
    b.require(matches>0,"missing negative leaf metadata")
    module.write_text(json.dumps(data))
    neg=dict(env); home=work/"negative-home";home.mkdir()
    neg["KOTLIN_CLI_JAVA_OPTIONS"]=f"-Duser.home={home} -Dmaven.repo.local={repo}"
    neg["TINYASR_WRONG_ARCH"]="1"
    output=run(*cli(consumer,neg,"run","-m","app","--build-dir="+str(work/"negative-build")),cwd=consumer,env=neg,capture=True)
    print(output)
    b.require(output.count("PASS Linux wrong architecture rejected before load")==1,"wrong arch receipt missing")


def main():
    arch=sys.argv[2] if len(sys.argv)>2 else "x64"
    b.require(arch in TARGETS and platform.system()=="Linux" and platform.machine()==TARGETS[arch][0],"wrong Linux runner architecture")
    work=Path(sys.argv[1]).resolve()
    work.mkdir(mode=0o700)
    env=ci.env_for(work,"linux-"+arch+"-jvm")
    ci.preflight("common-jvm",env)
    checkout=work/"source"
    ci.fetch_source(checkout)
    lib,digest,key=build_native(work,checkout,arch)
    jar=stage(work,lib,digest,key,env,arch)
    root=fixtures(work)
    consumer=work/"consumer";app=consumer/"app";(app/"src").mkdir(parents=True)
    copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    template=(ROOT/"spikes/alpha1-local-maven/jvm-consumer.module.yaml").read_text().replace("top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1",COORD)
    (app/"module.yaml").write_text(template)
    shutil.copy2(ROOT/"spikes/alpha1-local-maven/consumer/src/jvmMain/kotlin/Main.kt",app/"src/Main.kt")
    shutil.copy2(Path(__file__).with_name("Smoke.kt"),app/"src/Smoke.kt")
    env["TINYASR_PUBLIC_FIXTURES"]=str(root)
    env["TINYASR_EXPECTED_ARCH"]=arch
    env.pop("TINYASR_WRONG_ARCH",None)
    for name in ("TINYASR_RUST_TOOLCHAIN_DIR","RUSTUP_HOME","CARGO_HOME"):
        env.pop(name,None)
    env["PATH"]="/usr/bin:/bin"
    output=run(*cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),cwd=consumer,env=env,capture=True)
    print(output)
    b.require(output.count("PASS Linux "+arch+" ordinary ABI10 FILE LIVE CLOSE")==1,"runtime receipt missing")
    reject_wrong_arch(work,jar,consumer,env,arch)
    ci.summary("PASS Linux "+arch+" ordinary SDK FILE/LIVE/close and wrong architecture rejection; unsigned development candidate only; no release, attestation or other host claim.")

if __name__=="__main__":
    main()
