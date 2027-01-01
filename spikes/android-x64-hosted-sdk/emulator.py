"""Only a newly owned runner AVD and explicit dedicated loopback ADB transport."""
import hashlib
import os
import re
import signal
import socket
import stat
import subprocess
import time
import uuid
from pathlib import Path
from preflight import require,runner_root,api_probe


def free(port):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",port))


def listeners(port,proc):
    require(proc.poll() is None and os.getpgid(proc.pid)==proc.pid,"owned child exited/changed session")
    output=subprocess.check_output(["/usr/bin/ss","-H","-ltnp",f"sport = :{port}"],text=True)
    if not output.strip():return False
    for line in output.splitlines():
        fields=line.split()
        require(len(fields)>=6 and fields[3] in (f"127.0.0.1:{port}",f"[::1]:{port}"),"non-loopback/unexpected listener")
        pids=re.findall(r"pid=(\d+)",line)
        require(pids and all(os.getpgid(int(pid))==proc.pid and Path(f"/proc/{pid}").stat().st_uid==os.getuid()
                             for pid in pids),"listener not owned by exact process session/UID")
    return True


def terminate(proc):
    if proc is None:return
    if proc.poll() is None:
        require(os.getpgid(proc.pid)==proc.pid,"owned child process group changed")
        os.killpg(proc.pid,signal.SIGTERM)
        try:proc.wait(timeout=20)
        except subprocess.TimeoutExpired:
            require(os.getpgid(proc.pid)==proc.pid,"owned child group changed before kill")
            os.killpg(proc.pid,signal.SIGKILL);proc.wait(timeout=10)


def runtime(work,sdk,apk):
    runner_root();require(api_probe()==12,"KVM access no longer available")
    require(apk.is_file() and not apk.is_symlink(),"exact scratch APK required")
    with apk.open("rb") as stream:sha=hashlib.file_digest(stream,"sha256").hexdigest()
    name="tinyasr_sdk_probe_"+uuid.uuid4().hex[:12]
    home=work/"runtime-home";home.mkdir(mode=0o700)
    avd=work/"avd";android=work/"android-user";tmp=work/"runtime-tmp";tmp.mkdir(mode=0o700)
    ports=(15049,5580,5581)
    for port in ports:free(port)
    server_port,console,adb_port=ports;serial=f"127.0.0.1:{adb_port}"
    env={"PATH":"/usr/bin:/bin:/usr/sbin:/sbin","HOME":str(home),"TMPDIR":str(tmp),
         "JAVA_HOME":os.environ["JAVA_HOME"],"ANDROID_HOME":str(sdk),"ANDROID_SDK_ROOT":str(sdk),
         "ANDROID_USER_HOME":str(android),"ANDROID_AVD_HOME":str(avd),"ANDROID_EMULATOR_HOME":str(android),
         "ADB_SERVER_SOCKET":f"tcp:127.0.0.1:{server_port}","ANDROID_ADB_SERVER_PORT":str(server_port),
         "ADB_USB":"0","ADB_MDNS":"0","ADB_EMU":"0","LC_ALL":"C","QT_QPA_PLATFORM":"offscreen"}
    keydir=home/".android";keydir.mkdir(mode=0o700)
    env["ADB_VENDOR_KEYS"]=str(keydir/"adbkey")
    adb=sdk/"platform-tools/adb"
    subprocess.run([str(adb),"keygen",str(keydir/"adbkey")],env=env,timeout=20,check=True)
    # No enumeration of AVDs or devices; create the new exact private AVD.
    target=avd/(name+".avd")
    require(not target.exists() and not (avd/(name+".ini")).exists(),"AVD already exists")
    subprocess.run([str(sdk/"cmdline-tools/latest/bin/avdmanager"),"create","avd","--name",name,
                    "--package","system-images;android-36;default;x86_64","--path",str(target)],
                   input="no\n",text=True,env=env,timeout=90,check=True)
    require(target.is_dir() and (avd/(name+".ini")).is_file(),"owned AVD creation missing")
    server=None;emu=None;installed=False
    selector=[str(adb),"-H","127.0.0.1","-P",str(server_port),"-s",serial]
    package="spike.minifiedsdk";component=package+"/.MinifiedProbe"
    def own():
        require(listeners(server_port,server) and listeners(console,emu) and listeners(adb_port,emu),"owned ADB/emulator listeners absent")
    def call(*args,timeout=20,check=True):
        own()
        return subprocess.run(selector+list(args),env=env,text=True,capture_output=True,timeout=timeout,check=check)
    def serial_check():
        require(call("get-serialno").stdout.strip()==serial,"explicit emulator serial differs")
    try:
        with (work/"adb.log").open("w") as server_log,(work/"emulator.log").open("w") as emu_log:
            server=subprocess.Popen([str(adb),"-L",f"tcp:127.0.0.1:{server_port}","nodaemon","server"],env=env,
                                    stdout=server_log,stderr=subprocess.STDOUT,start_new_session=True)
            emu=subprocess.Popen([str(sdk/"emulator/emulator"),"-avd",name,"-ports",f"{console},{adb_port}",
                                  "-no-window","-no-audio","-camera-back","none","-camera-front","none",
                                  "-no-snapshot","-no-boot-anim","-accel","on","-gpu","swiftshader_indirect",
                                  "-memory","2048","-cores","2"],env=env,
                                 stdout=emu_log,stderr=subprocess.STDOUT,start_new_session=True)
            deadline=time.monotonic()+180
            while time.monotonic()<deadline:
                if listeners(server_port,server) and listeners(console,emu) and listeners(adb_port,emu):break
                time.sleep(1)
            else:raise TimeoutError("owned emulator listeners not ready")
            own()
            connected=subprocess.run([str(adb),"-H","127.0.0.1","-P",str(server_port),"connect",serial],
                                      env=env,text=True,capture_output=True,timeout=30,check=True)
            require(("connected to "+serial) in connected.stdout,"explicit transport connect not established")
            deadline=time.monotonic()+240
            while time.monotonic()<deadline:
                if call("get-state",check=False).stdout.strip()=="device":
                    serial_check()
                    if call("shell","getprop","sys.boot_completed",check=False).stdout.strip()=="1":break
                time.sleep(2)
            else:raise TimeoutError("owned emulator boot not ready")
            serial_check()
            def prop(name):return call("shell","getprop",name).stdout.strip()
            observed={"abi":prop("ro.product.cpu.abi"),"api":prop("ro.build.version.sdk"),
                      "release":prop("ro.build.version.release"),"qemu":prop("ro.kernel.qemu"),
                      "page":call("shell","getconf","PAGESIZE").stdout.strip()}
            require(observed["abi"]=="x86_64" and observed["api"]=="36" and observed["release"]=="16" and
                    observed["qemu"]=="1" and observed["page"] in ("4096","16384"),"unexpected owned guest identity")
            print("Actual owned Android x64 guest",observed,flush=True)
            absent=call("shell","pm","path",package,check=False)
            require(absent.stdout.strip()=="","test package unexpectedly present")
            serial_check()
            with apk.open("rb") as stream:require(hashlib.file_digest(stream,"sha256").hexdigest()==sha,"APK changed")
            install=call("install",str(apk),timeout=120)
            require(install.stdout.strip().endswith("Success"),"exact APK install failed")
            installed=True
            serial_check()
            result=call("shell","-T","am","instrument","-w","-r",component,timeout=180)
            matches=re.findall(r"(?m)^INSTRUMENTATION_RESULT: receipt=(PASS abi=10 fileUnits=\d+ liveUnits=\d+ fileAutoExact=true liveAutoExact=true cancelNoTerminal=true reuseSilence=true closed=true blobs=3 decodedBytes=43570770 markers=2)\s*$",result.stdout)
            require(len(matches)==1 and re.search(r"(?m)^INSTRUMENTATION_CODE: -1\s*$",result.stdout),"exact ordinary minified runtime success receipt missing")
            print("Actual isolated Android x64 minified SDK:",matches[0],flush=True)
    finally:
        try:
            if installed:
                serial_check()
                require(call("uninstall",package,timeout=45).stdout.strip().endswith("Success"),"owned test package cleanup failed")
                print("PASS exact owned package removed",flush=True)
        finally:
            try:terminate(emu)
            finally:terminate(server)
            for port in ports:free(port)
            print("PASS exact owned emulator and ADB children stopped; ports free",flush=True)
