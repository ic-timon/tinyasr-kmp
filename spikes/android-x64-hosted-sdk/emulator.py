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


def create_avd(sdk,avd_home,name):
    """Explicit private emulator config; no SDK-manager package-registration
    fiction. The exact pinned image/archive was verified by the producer.
    Format follows the existing project-owned avdmanager-generated .ini
    and config.ini, restricted to actual x86 API36 default AOSP image.
    """
    require(re.fullmatch(r"tinyasr_sdk_probe_[a-f0-9]{12}",name),"invalid owned AVD name")
    require(avd_home.absolute()==avd_home.resolve(strict=True) and
            stat.S_IMODE(avd_home.stat().st_mode)==0o700 and avd_home.stat().st_uid==os.getuid(),
            "ordinary private AVD directory required")
    image_rel="system-images/android-36/default/x86_64/"
    image=sdk/image_rel
    require(image.resolve(strict=True)==image and image.is_dir(),"exact private image directory required")
    props=image/"source.properties"
    require(props.is_file() and not props.is_symlink(),"image properties missing")
    rows=dict(line.split("=",1) for line in props.read_text().splitlines() if "=" in line and not line.startswith("#"))
    rows={key.strip():value.strip() for key,value in rows.items()}
    require(rows.get("Pkg.Revision")=="2" and rows.get("AndroidVersion.ApiLevel")=="36" and
            rows.get("SystemImage.Abi")=="x86_64" and rows.get("SystemImage.TagId")=="default",
            "exact image revision/API/ABI/tag differs")
    # Exact modern layout from the pinned API36 rev2 ZIP central directory.
    # The emulator recognizes the empty_data_disk marker in its data-init
    # directory and creates owned ext4 userdata; no legacy userdata.img fallback.
    for filename in ("system.img","vendor.img","ramdisk.img","kernel-ranchu",
                     "data/empty_data_disk","build.prop","encryptionkey.img",
                     "advancedFeatures.ini","kernel_cmdline.txt"):
        path=image/filename
        require(path.is_file() and path.resolve()==path,
                "expected pinned image file missing: "+filename)
    binary=sdk/"emulator/emulator"
    require(binary.is_file() and not binary.is_symlink(),"verified emulator executable missing")
    target=avd_home/(name+".avd");ini=avd_home/(name+".ini")
    require(not target.exists() and not target.is_symlink() and not ini.exists() and not ini.is_symlink(),
            "AVD already exists")
    target.mkdir(mode=0o700)
    config={
        "avd.ini.encoding":"UTF-8","avd.id":name,"avd.name":name,"target":"android-36",
        "abi.type":"x86_64","hw.cpu.arch":"x86_64","tag.id":"default",
        "tag.display":"Default Android System Image","image.sysdir.1":image_rel,
        "PlayStore.enabled":"no","hw.cpu.ncore":"2","hw.ramSize":"2048",
        "hw.lcd.width":"320","hw.lcd.height":"640","hw.lcd.density":"160",
        "hw.gpu.enabled":"yes","hw.gpu.mode":"swiftshader_indirect","hw.keyboard":"no",
        "hw.audioInput":"no","hw.audioOutput":"no","hw.camera.back":"none","hw.camera.front":"none",
        "hw.sdCard":"no","disk.dataPartition.size":"4G","disk.cachePartition":"yes",
        "disk.cachePartition.size":"66MB","fastboot.forceColdBoot":"yes","fastboot.forceFastBoot":"no",
        "firstboot.bootFromDownloadableSnapshot":"no","firstboot.bootFromLocalSnapshot":"no",
        "firstboot.saveToLocalSnapshot":"no",
    }
    with (target/"config.ini").open("x") as f:
        f.write("".join(f"{key}={value}\n" for key,value in config.items()))
    with ini.open("x") as f:
        f.write(f"avd.ini.encoding=UTF-8\npath={target}\ntarget=android-36\n")
    return target


def runtime(work,sdk,build_after_guest_boot,loader_dirs=()):
    runner_root();require(api_probe()==12,"KVM access no longer available")
    name="tinyasr_sdk_probe_"+uuid.uuid4().hex[:12]
    home=work/"runtime-home";home.mkdir(mode=0o700)
    avd=work/"avd";android=work/"android-user";tmp=work/"runtime-tmp";tmp.mkdir(mode=0o700)
    emulator_home=work/"emulator-home";emulator_home.mkdir(mode=0o700)
    ports=(15049,5580,5581)
    for port in ports:free(port)
    server_port,console,adb_port=ports;serial=f"127.0.0.1:{adb_port}"
    env={"PATH":"/usr/bin:/bin:/usr/sbin:/sbin","HOME":str(home),"TMPDIR":str(tmp),
         "JAVA_HOME":os.environ["JAVA_HOME"],"ANDROID_HOME":str(sdk),"ANDROID_SDK_ROOT":str(sdk),
         "ANDROID_USER_HOME":str(android),"ANDROID_AVD_HOME":str(avd),"ANDROID_EMULATOR_HOME":str(emulator_home),
         "ADB_SERVER_SOCKET":f"tcp:127.0.0.1:{server_port}","ANDROID_ADB_SERVER_PORT":str(server_port),
         "ADB_USB":"0","ADB_MDNS":"0","ADB_EMU":"0","ADB_LOCAL_TRANSPORT_MAX_PORT":"5554",
         "ADB_MDNS_AUTO_CONNECT":"","LC_ALL":"C","QT_QPA_PLATFORM":"offscreen"}
    keydir=home/".android";keydir.mkdir(mode=0o700)
    env["ADB_VENDOR_KEYS"]=str(keydir/"adbkey")
    adb=sdk/"platform-tools/adb"
    subprocess.run([str(adb),"keygen",str(keydir/"adbkey")],env=env,timeout=20,check=True)
    emulator_env=dict(env)
    if loader_dirs:
        require(all(path.resolve(strict=True).is_relative_to(work) and path.is_dir() for path in loader_dirs),"private child runtime path differs")
        emulator_env["LD_LIBRARY_PATH"]=":".join(map(str,loader_dirs))
    # No avdmanager/sdkmanager registration dependency or broad device
    # listing. Read exact verified image properties and create only this
    # explicit private AVD config; userdata generated by emulator itself.
    version=subprocess.check_output([str(sdk/"emulator/emulator"),"-version"],env=emulator_env,text=True,
                                    stderr=subprocess.STDOUT,timeout=20)
    require(re.search(r"Android emulator version 37\.3\.10(?:\.0)?(?:\s|$)",version) is not None,
            "actual emulator executable version mismatch")
    create_avd(sdk,avd,name)
    print("PASS pinned emulator executable 37.3.10 and exact private x86 AVD configuration created",flush=True)
    server=None;emu=None;installed=False;ownership=True
    selector=[str(adb),"-H","127.0.0.1","-P",str(server_port),"-s",serial]
    package="spike.minifiedsdk";component=package+"/.MinifiedProbe"
    def own():
        nonlocal ownership
        require(ownership,"terminal ADB/emulator identity loss")
        try:
            require(listeners(server_port,server) and listeners(console,emu) and listeners(adb_port,emu),"owned ADB/emulator listeners absent")
        except BaseException:
            ownership=False
            raise
    def call(*args,timeout=20,check=True):
        own()
        result=subprocess.run(selector+list(args),env=env,text=True,capture_output=True,timeout=timeout,check=False)
        own()
        if check:result.check_returncode()
        return result
    def serial_check():
        nonlocal ownership
        try:
            require(call("get-state").stdout.strip()=="device" and call("get-serialno").stdout.strip()==serial,
                    "explicit emulator serial differs")
        except BaseException:
            ownership=False
            raise
    try:
        with (work/"adb.log").open("w") as server_log,(work/"emulator.log").open("w") as emu_log:
            server=subprocess.Popen([str(adb),"-L",f"tcp:127.0.0.1:{server_port}","server","nodaemon"],env=env,
                                    stdout=server_log,stderr=subprocess.STDOUT,start_new_session=True)
            emu=subprocess.Popen([str(sdk/"emulator/emulator"),"-avd",name,"-port",str(console),
                                  "-no-window","-no-audio","-camera-back","none","-camera-front","none",
                                  "-no-snapshot","-no-snapshot-save","-no-boot-anim","-accel","on","-gpu","swiftshader_indirect",
                                  "-memory","2048","-cores","2"],env=emulator_env,
                                 stdout=emu_log,stderr=subprocess.STDOUT,start_new_session=True)
            deadline=time.monotonic()+180
            while time.monotonic()<deadline:
                if listeners(server_port,server) and listeners(console,emu) and listeners(adb_port,emu):break
                time.sleep(1)
            else:raise TimeoutError("owned emulator listeners not ready")
            own()
            # The host listener can precede guest adbd readiness; bounded
            # same-target readiness only, no restart or fallback device.
            time.sleep(15)
            deadline=time.monotonic()+240
            attempts=0;next_connect=0.0
            while time.monotonic()<deadline:
                own()
                if attempts<2 and time.monotonic()>=next_connect:
                    connected=subprocess.run([str(adb),"-H","127.0.0.1","-P",str(server_port),"connect",serial],
                                              env=env,text=True,capture_output=True,timeout=30,check=False)
                    own()
                    attempts+=1;next_connect=time.monotonic()+45
                    print("Exact transport connect attempt",attempts,connected.returncode,flush=True)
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
            # No NDK/Gradle/Rust/model or build work before actual guest
            # boot. This callback runs on host, not in the guest.
            apk=build_after_guest_boot()
            require(apk.is_file() and not apk.is_symlink() and apk.resolve().is_relative_to(work),"exact scratch APK required")
            with apk.open("rb") as stream:sha=hashlib.file_digest(stream,"sha256").hexdigest()
            serial_check()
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
    except BaseException:
        # Only bounded errors from our own emulator process, never guest
        # logcat, transcript, audio, or device-wide logs.
        log=work/"emulator.log"
        if log.is_file():
            with log.open("rb") as stream:
                stream.seek(max(0,log.stat().st_size-16384))
                tail=stream.read(16384).decode("utf-8",errors="replace")
            errors=[line for line in tail.splitlines() if re.search(r"(?i)\b(error|fatal|panic)\b",line)]
            for line in errors[-4:]:
                print("Owned emulator diagnostic:",line.replace(str(work),"<scratch>")[:240],flush=True)
        raise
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
