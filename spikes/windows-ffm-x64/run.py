#!/usr/bin/env python3
"""Windows FFM development projection only. Existing JDK25, private Maven."""
import os
import platform
import shutil
import sys
import tempfile
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"spikes/windows-x64-jvm"))
import importlib.util
spec=importlib.util.spec_from_file_location("windows_build", ROOT/"spikes/windows-x64-jvm/run.py")
windows=importlib.util.module_from_spec(spec)
spec.loader.exec_module(windows)
shared=windows.shared
b,ci=shared.b,shared.ci
COORD="top.aporia.tinyasr:tinyasr-kmp:0.0.1-windows-ffm-development"

def project(module):
    f=module/"src@jvm/jni/JvmRuntime.kt"
    s=f.read_text()
    block='''            if (platform == JvmRuntimePlatform.WINDOWS_X64)
                throw runtimeFailure("Windows packaged JNI admission not yet verified")
'''
    b.require(s.count(block)==1,"projection unsupported block mismatch")
    s=s.replace(block,"")
    block='''                    RuntimeExtraction.extract(Path.of(System.getProperty("java.io.tmpdir")), manifest, input, platform).use { extraction ->'''
    b.require(s.count(block)==1,"projection runtime extraction mismatch")
    s=s.replace(block,'''                    if (platform == JvmRuntimePlatform.WINDOWS_X64)
                        WindowsAdmission.load(Path.of(requireNotNull(System.getProperty("tinyasr.ffm.runtime.dir"))), manifest, input)
                    else RuntimeExtraction.extract(Path.of(System.getProperty("java.io.tmpdir")), manifest, input, platform).use { extraction ->''')
    f.write_text(s)
    shutil.copyfile(Path(__file__).with_name("WindowsAdmission.kt"),f.with_name("WindowsAdmission.kt"))

def pinned_jdk(version):
    lines=version.splitlines()
    return bool(lines and lines[0].split()[:2]==["openjdk","25.0.5.1"] and
                any(line.startswith("OpenJDK Runtime Environment Temurin-25.0.5.1+2 (build 25.0.5.1+2-") for line in lines))

def main():
    b.require(platform.system()=="Windows" and platform.machine().lower() in ("amd64","x86_64"),"wrong runner")
    work=Path(sys.argv[1]).resolve();work.mkdir()
    env=ci.env_for(work,"windows-ffm-x64")
    home=work/"cache"/ci.job_key("windows-ffm-x64")/"home"
    env["KOTLIN_CLI_JAVA_OPTIONS"]=f"-Duser.home={home.as_posix()} -Dmaven.repo.local={(work/'maven').as_posix()}"
    version=shared.run(Path(env["JAVA_HOME"])/"bin/java.exe","--version",capture=True)
    print(version,flush=True)
    b.require(pinned_jdk(version),"preinstalled pinned JDK25 unavailable")
    shared.run(sys.executable,ROOT/"scripts/verify-toolchain-lock.py",env=env)
    checkout=work/"source";ci.fetch_source(checkout)
    lib,digest,key=windows.build_native(work,checkout)
    shared.stage(work,lib,digest,key,env,"x64","windows",COORD,prototype=project)
    root=shared.fixtures(work)
    consumer=work/"consumer";app=consumer/"app";(app/"src").mkdir(parents=True)
    shared.copy_wrapper(consumer)
    (consumer/"project.yaml").write_text("modules: [app]\n")
    template=(ROOT/"spikes/alpha1-local-maven/jvm-consumer.module.yaml").read_text().replace(
        "top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1",COORD).replace("version: 21","version: 25").replace("release: 21","release: 25")
    (app/"module.yaml").write_text(template)
    shutil.copyfile(ROOT/"spikes/alpha1-local-maven/consumer/src/jvmMain/kotlin/Main.kt",app/"src/Main.kt")
    s=(ROOT/"spikes/linux-x64-jvm/Smoke.kt").read_text().replace('println("PASS Linux $arch ordinary ABI10 FILE LIVE CLOSE")','println("PASS Windows FFM ordinary ABI10 FILE LIVE CLOSE")')
    (app/"src/Smoke.kt").write_text(s)
    runtime=work/"runtime";runtime.mkdir()
    env["TINYASR_EXPECTED_ARCH"]="x64"
    env["TINYASR_PUBLIC_FIXTURES"]=str(root)
    # Explicit opt-in on this consumer process tree only; never set globally.
    # Exact alternate runner-user-owned temp root, not a general shared
    # cache, not a fallback. The FFM gate still checks every owner/ACL,
    # physical component, open handle and actual NTFS volume.
    local=Path(os.environ["LOCALAPPDATA"])/"Temp"
    b.require(local.is_absolute() and local.drive.upper()=="C:" and local.is_dir() and not local.is_symlink(),
              "runner-local C: temp unavailable")
    private=Path(tempfile.mkdtemp(prefix="tinyasr-ffm-owned-",dir=local))
    env["JAVA_TOOL_OPTIONS"]=("--enable-native-access=ALL-UNNAMED -Djava.io.tmpdir="+runtime.as_posix()+
        ' -Dtinyasr.ffm.runtime.dir="'+private.as_posix()+'"')
    try:
        output=shared.run(*shared.cli(consumer,env,"run","-m","app","--build-dir="+str(work/"consumer-build")),cwd=consumer,env=env,capture=True)
        print(output)
        b.require(output.count("PASS Windows FFM ordinary ABI10 FILE LIVE CLOSE")==1,"runtime receipt missing")
    finally:
        # Exact empty project directory only. Never recursively remove a
        # mapped/uncertain child; isolated hosted runner discards scratch.
        try: private.rmdir()
        except OSError: print("Private FFM scratch retained (not empty or uncertain)",flush=True)

if __name__=="__main__":main()
