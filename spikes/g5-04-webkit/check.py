"""Existing exact #140 project scratch fixture only, no browser install or Safari."""
import hashlib
import http.server
import os
from pathlib import Path
import subprocess
import sys
import threading

HERE=Path(__file__).resolve().parent
PINS={
    "wasm":"feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7",
    "pcm":"06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f",
    "app.wasm":"96dd6c21f7b559da2d8571e25454b412158320a774b0c2f63e33b64b974defec",
    "tinyasr-models/latin/en-es-it-pt.tzf.gz.pack":"7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20",
    "tinyasr-models/common/silero_vad.onnx.gz.pack":"4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
    "tinyasr-models/common/tinylid.bin.gz.pack":"40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876",
}
SCRIPTS={
    "app.mjs":"50dd7587403d972a7c0de1457895ea34b935ac3db259a95e888839158809bd2f",
    "app.import-object.mjs":"f8845bd2cea6a8822e4c0ed9354df936f450c017a66f6be9a9d94e0900050f44",
    "app.js-builtins.mjs":"4144f1d0f3279210f5b8ead6479713b7d962150f57d28193d1138475a6bff900",
    "client.mjs":"f7a20b9f9bc09d77602848640a2d00c33a95b08abd7726d77eb98496724270bc",
    "worker.mjs":"a4a099c0fe7d97c8243de5352faca257d5de8e4d895aef4f61ab35033dbcfcec",
    "abi.js":"340c9ab0f5f1abedd8589c2b3e6a3361caa1d4fbb3438266ff8f1c4d5a1a1285",
    "model-store.mjs":"62d5d0df12f4c427f9e25f7092833edd14c9b0aedcc3c6027a00b3f028367b4c",
    "kotlin-bridge.mjs":"2d43d90e39fdc79a7de4825bc70a53317d2166c75738d4a4176888021c40c8f4",
    "cancel-host.mjs":"6dd9e114a009f7608cf8c67b84422efab596b62141da0048409f0ff9f226aab2",
}
def verified_files(root):
    files={}
    for name,pin in (PINS|SCRIPTS).items():
        p=root/name
        if p.resolve()!=p or not p.is_file():raise ValueError("invalid exact fixture")
        with p.open("rb") as f: digest=hashlib.file_digest(f,"sha256").hexdigest()
        if digest!=pin:raise ValueError("fixture mismatch")
        print("fixture",name,digest,flush=True)
        files["/"+name]=p
    files["/"]=HERE.parent/"g5-02-worker/index.html"
    files["/smoke.mjs"]=HERE/"entry.mjs"
    return files

def main():
    root,work=map(lambda p:Path(p).resolve(strict=True),sys.argv[1:])
    if not all(p.is_relative_to(Path("/private/tmp")) for p in (root,work)):
        raise ValueError("private scratch only")
    files=verified_files(root)
    counts={}
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self,*_args):pass
        def do_GET(self):
            p=files.get(self.path)
            if p is None:self.send_error(404);return
            counts[self.path]=counts.get(self.path,0)+1
            self.send_response(200)
            self.send_header("Content-Length",str(p.stat().st_size))
            self.send_header("Content-Type","text/html" if self.path=="/" else "application/wasm" if self.path.endswith(".wasm") else "text/javascript" if self.path.endswith((".js",".mjs")) else "application/octet-stream")
            self.send_header("Cache-Control","no-store")
            self.send_header("Content-Security-Policy","default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self'; connect-src 'self'; object-src 'none'; media-src 'none'; frame-src 'none'")
            self.end_headers()
            with p.open("rb") as stream:
                while chunk:=stream.read(1<<20):self.wfile.write(chunk)
    server=http.server.ThreadingHTTPServer(("127.0.0.1",0),Handler)
    thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
    profile='(version 1)(allow default)(deny network*)(allow network-bind (local ip "localhost:*"))(allow network-inbound (local ip "localhost:*"))(allow network-outbound (remote ip "localhost:*"))'
    env={"PATH":"/usr/bin:/bin:/usr/sbin:/sbin","HOME":str(work/"home"),"TMPDIR":str(work/"tmp"),"XDG_CACHE_HOME":str(work/"cache")}
    try:
        result=subprocess.run(["/usr/bin/sandbox-exec","-p",profile,str(work/"probe"),f"http://127.0.0.1:{server.server_port}/"],env=env,timeout=125)
    finally:
        server.shutdown();server.server_close();thread.join()
    assets={k:v for k,v in counts.items() if k.startswith("/tinyasr-models/")}
    print("requests",assets,flush=True)
    if result.returncode or assets!={"/"+name:1 for name in PINS if name.endswith(".pack")}:raise SystemExit(1)
if __name__=="__main__":main()
