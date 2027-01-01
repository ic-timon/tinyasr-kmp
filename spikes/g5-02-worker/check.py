#!/usr/bin/env python3
"""Private browser Worker smoke; never installs or uses a default browser."""
import argparse
import importlib.util
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.dont_write_bytecode=True
spec=importlib.util.spec_from_file_location("prior_browser",ROOT/"spikes/g5-01-wasm/check-browser.py")
browser=importlib.util.module_from_spec(spec);spec.loader.exec_module(browser)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("wasm","fixtures","browser-root","work"):
        p.add_argument("--"+name,type=Path,required=True)
    p.add_argument("--cache-models",type=Path,help="explicit verified gzip directory for G5-03 cache smoke")
    p.add_argument("--typed-app",type=Path,help="explicit isolated compiled Kotlin/Wasm app for G5-04")
    p.add_argument("--audio",action="store_true",help="test-only injected browser media APIs, never actual capture")
    p.add_argument("--catalog",action="store_true",help="include pinned Mandarin/LID fixtures for Kotlin/Wasm catalog smoke")
    p.add_argument("--pack-resources",type=Path,help="explicit selected private browser model pack static tree")
    p.add_argument("--paragraph",action="store_true",help="include pinned TinyPar gzip for public context/paragraph smoke")
    p.add_argument("--latin-only",action="store_true",help="select only Latin/common static packs with typed catalog consumer")
    a=p.parse_args()
    if a.latin_only and (not a.catalog or a.pack_resources is None or a.paragraph):
        raise ValueError("Latin-only needs catalog static pack resources without paragraph")
    if a.audio and (a.typed_app is None or a.catalog):
        raise ValueError("audio fake smoke needs explicit typed app and English only")
    if a.paragraph and not a.catalog:
        raise ValueError("paragraph smoke needs explicit catalog assets")
    if a.pack_resources is not None and not a.catalog:
        raise ValueError("pack resources require catalog")
    if a.catalog and (a.typed_app is None or a.cache_models is None):
        raise ValueError("catalog requires typed app and pinned models")
    if a.typed_app is not None and a.cache_models is None:
        raise ValueError("typed app requires explicit pinned gzip fixtures")
    tmp=Path("/tmp").resolve();root=a.browser_root.resolve();work=a.work.absolute()
    if not root.is_relative_to(tmp) or not work.parent.resolve().is_relative_to(tmp) or work.exists() or work.is_symlink():
        raise ValueError("dedicated scratch only")
    if root.name!="chromium_headless_shell-1248" or browser.tree(root)!=browser.TREE_SHA:
        raise ValueError("existing private browser pin differs")
    work.mkdir(mode=0o700);work=work.resolve()
    for name in ("cache","profile","home","tmp"):(work/name).mkdir(mode=0o700)
    shell=work/"cache"/root.name
    subprocess.run(["/bin/cp","-cR",str(root),str(shell)],check=True)
    if browser.tree(shell)!=browser.TREE_SHA:raise ValueError("browser clone differs")
    files={}
    models=a.fixtures/"models-粵語🙂"
    data={"/wasm":a.wasm,"/asr":models/"en-es-it-pt.tzf","/vad":models/"silero_vad.onnx",
          "/pcm":a.fixtures/"pcm/en.f32le"}
    import hashlib
    pins={
        "/wasm":(885977,"feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7"),
        "/asr":(36923569,"93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        "/vad":(2204103,"f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        "/pcm":(482560,"06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f"),
    }
    if a.cache_models is not None:
        data.update({"/asr-gzip":a.cache_models/"en-es-it-pt.tzf.gz","/vad-gzip":a.cache_models/"silero_vad.onnx.gz"})
        pins.update({
            "/asr-gzip":(32201841,"7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"),
            "/vad-gzip":(1936861,"4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"),
        })
    if a.catalog:
        data.update({"/zh-gzip":a.cache_models/"zh.tzf.gz","/lid-gzip":a.cache_models/"tinylid.bin.gz",
                     "/zh-pcm":a.fixtures/"pcm/zh.f32le"})
        pins.update({
            "/zh-gzip":(37248428,"533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59"),
            "/lid-gzip":(3877996,"40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876"),
            "/zh-pcm":(357120,"0a61d6c89eefb984c3bbccde0fb95497e5a1b3508f3f2c70da9996a5faf5d695"),
        })
    if a.latin_only:
        for key in ("/zh-gzip", "/zh-pcm"):
            data.pop(key)
            pins.pop(key)
    if a.paragraph:
        data["/paragraph-gzip"]=a.cache_models/"tinypar.tpar.gz"
        pins["/paragraph-gzip"]=(714826,"cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50")
    if a.pack_resources is not None:
        resources=a.pack_resources.resolve(strict=True)
        if not resources.is_relative_to(tmp):
            raise ValueError("private model pack resources required")
        selected={
            "/asr-gzip":"tinyasr-models/latin/en-es-it-pt.tzf.gz.pack",
            "/vad-gzip":"tinyasr-models/common/silero_vad.onnx.gz.pack",
            "/lid-gzip":"tinyasr-models/common/tinylid.bin.gz.pack",
            "/zh-gzip":"tinyasr-models/mandarin/zh.tzf.gz.pack",
        }
        if a.latin_only:
            selected.pop("/zh-gzip")
        if a.paragraph:
            selected["/paragraph-gzip"]="tinyasr-models/paragraph/tinypar.tpar.gz.pack"
        actual={str(path.relative_to(resources)) for path in resources.rglob("*.pack")}
        if actual!=set(selected.values()):
            raise ValueError("unexpected selected model resource set")
        for old,name in selected.items():
            path=resources/name
            if path.resolve()!=path:
                raise ValueError("model resource path must not escape")
            data.pop(old)
            data["/"+name]=path
            pins["/"+name]=pins.pop(old)
    for key,path in data.items():
        if path.is_symlink() or not path.is_file() or path.stat().st_size!=pins[key][0]:
            raise ValueError("fixture size differs")
        with path.open("rb") as stream:
            if hashlib.file_digest(stream,"sha256").hexdigest()!=pins[key][1]:raise ValueError("fixture digest differs")
        dest=work/key[1:]
        dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(path,dest)
        files[key]={"path":str(dest),"type":"application/octet-stream"}
    scripts={"/":Path(__file__).with_name("index.html"),
                      "/smoke.mjs":Path(__file__).with_name("smoke.mjs"),
                      "/broken-worker.mjs":Path(__file__).with_name("broken-worker.mjs"),
                      "/silent-worker.mjs":Path(__file__).with_name("silent-worker.mjs"),
                      "/client.mjs":ROOT/"tinyasr-web/client.mjs","/worker.mjs":ROOT/"tinyasr-web/worker.mjs",
                      "/abi.js":ROOT/"spikes/g5-01-wasm/abi.js"}
    if a.cache_models is not None:
        scripts["/smoke.mjs"]=ROOT/"spikes/g5-03-model-store/smoke.mjs"
        scripts["/model-store.mjs"]=ROOT/"tinyasr-web/model-store.mjs"
    if a.typed_app is not None:
        app=a.typed_app.resolve(strict=True)
        if not app.is_relative_to(tmp):
            raise ValueError("typed consumer must be built in scratch")
        scripts["/smoke.mjs"]=ROOT/"spikes/g5-04-kotlin-web/entry.mjs"
        scripts["/kotlin-bridge.mjs"]=ROOT/"tinyasr-web/kotlin-bridge.mjs"
        scripts["/cancel-host.mjs"]=ROOT/"spikes/g5-04-kotlin-web/cancel-host.mjs"
        for name in ("app.mjs","app.import-object.mjs","app.js-builtins.mjs","app.wasm"):
            path=app/name
            if path.is_symlink() or not path.is_file() or path.stat().st_size>16*1024*1024:
                raise ValueError("invalid explicit compiled consumer artifact")
            scripts["/"+name]=path
    if a.audio:
        scripts["/smoke.mjs"]=ROOT/"spikes/g8-06-web-audio/entry.mjs"
        scripts["/fake-media.mjs"]=ROOT/"spikes/g8-06-web-audio/fake-media.mjs"
        scripts["/capture.mjs"]=ROOT/"tinyasr-audio/web/capture.mjs"
        scripts["/capture-worklet.mjs"]=ROOT/"tinyasr-audio/web/capture-worklet.mjs"
    for url,path in scripts.items():
        dest=work/path.name;shutil.copyfile(path,dest)
        files[url]={"path":str(dest),"type":"text/html" if url=="/" else "application/wasm" if url.endswith(".wasm") else "text/javascript"}
    env={"PATH":"/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin","HOME":str(work/"home"),
         "TMPDIR":str(work/"tmp"),"XDG_CACHE_HOME":str(work/"home/cache"),
         "PLAYWRIGHT_BROWSERS_PATH":str(work/"cache"),"PLAYWRIGHT_SKIP_BROWSER_GC":"1"}
    config=work/"config.json";config.write_text(json.dumps({"files":files,"exe":str(shell/browser.EXE),
                                                            "env":env,"profile":str(work/"profile")}))
    # Local loopback server only. Chromium inherits this rule; nested seatbelt
    # is not supported. The page/Worker also use same-origin CSP.
    profile='(version 1)(allow default)(deny network*)(allow network-bind (local ip "localhost:*"))(allow network-inbound (local ip "localhost:*"))(allow network-outbound (remote ip "localhost:*"))'
    subprocess.run(["/usr/bin/sandbox-exec","-p",profile,"node",str(Path(__file__).with_name("run.mjs")),str(config)],
                   env=env,timeout=150,check=True)
if __name__=="__main__":main()
