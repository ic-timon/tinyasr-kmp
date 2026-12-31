#!/usr/bin/env python3
"""Pinned local headless-shell smoke, not a browser installation or Worker."""
import argparse
import base64
import hashlib
import json
import os
import stat
import subprocess
from html.parser import HTMLParser
from pathlib import Path

ROOT=Path(__file__).resolve().parent
# Previously verified project-owned official shell revision; never use
# user/default Playwright cache or a normal installed browser executable.
TREE_SHA="80fa217403ab5b7142461758ad9d7ecfd5cca3ac0bbe5aba1f02a1bf2ebe6220"
EXE="chrome-headless-shell-mac-arm64/chrome-headless-shell"

def tree(path):
    listing=[]
    for f in sorted(path.rglob("*")):
        rel=f.relative_to(path).as_posix();mode=f.lstat().st_mode
        if stat.S_ISLNK(mode):
            if not f.resolve().is_relative_to(path.resolve()):raise ValueError("external browser symlink")
            listing.append((rel,"symlink",os.readlink(f)))
        elif stat.S_ISREG(mode):
            with f.open("rb") as s:digest=hashlib.file_digest(s,"sha256").hexdigest()
            listing.append((rel,mode&0o7777,f.stat().st_size,digest))
        elif stat.S_ISDIR(mode):listing.append((rel,"dir",mode&0o7777))
        else:raise ValueError("nonregular browser entry")
    return hashlib.sha256(json.dumps(listing,separators=(",",":"),ensure_ascii=False).encode()).hexdigest()

class Text(HTMLParser):
    def __init__(self):super().__init__();self.text=[]
    def handle_data(self,data):self.text.append(data)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--wasm",type=Path,required=True);p.add_argument("--sha256",required=True)
    p.add_argument("--browser-root",type=Path,required=True);p.add_argument("--work",type=Path,required=True)
    a=p.parse_args();tmp=Path("/tmp").resolve();root=a.browser_root.resolve();work=a.work.absolute()
    if not root.is_relative_to(tmp) or not work.parent.resolve().is_relative_to(tmp) or work.exists() or work.is_symlink():
        raise ValueError("dedicated existing scratch browser and new scratch work required")
    if root.name!="chromium_headless_shell-1248" or tree(root)!=TREE_SHA:
        raise ValueError("browser tree differs from verified private scratch revision")
    if a.wasm.is_symlink() or not a.wasm.is_file() or a.wasm.stat().st_size>8*1024*1024:
        raise ValueError("explicit bounded regular Wasm required")
    payload=a.wasm.read_bytes()
    if hashlib.sha256(payload).hexdigest()!=a.sha256:raise ValueError("Wasm digest mismatch")
    work.mkdir(mode=0o700);work=work.resolve()
    for name in ("cache","profile","home","tmp"):(work/name).mkdir(mode=0o700)
    shell=work/"cache"/root.name
    subprocess.run(["/bin/cp","-cR",str(root),str(shell)],check=True)
    if tree(shell)!=TREE_SHA:raise ValueError("scratch clone differs")
    # Use only pinned local data, no JS from URL. Remove script from dumped
    # DOM by replacing body text with the bounded response.
    owned=work/"input.wasm";owned.write_bytes(payload)
    encoded=base64.b64encode(payload).decode("ascii")
    script=(ROOT/"abi.js").read_text()
    page=work/"smoke.html"
    page.write_text("<html><body><script>"+script+"\ntry {const bytes=Uint8Array.from(atob("+repr(encoded)+
                    "),c=>c.charCodeAt(0));document.body.textContent=JSON.stringify(checkTinyAsrWasm(bytes));}"
                    "catch(e){document.body.textContent='FAIL '+e.message;}</script></body></html>")
    env={"PATH":"/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin","HOME":str(work/"home"),"TMPDIR":str(work/"tmp"),
         "XDG_CACHE_HOME":str(work/"home/cache"),"PLAYWRIGHT_BROWSERS_PATH":str(work/"cache"),
         "PLAYWRIGHT_SKIP_BROWSER_GC":"1"}
    # Chromium cannot initialize its nested seatbelt under the external
    # seatbelt. Only this verified local page is allowed, externally
    # network-denied, disposable profile; no user browser settings.
    command=["/usr/bin/sandbox-exec","-p","(version 1)(allow default)(deny network*)",str(shell/EXE),
             "--headless","--no-sandbox","--disable-gpu","--disable-background-networking",
             "--disable-sync","--disable-component-update","--disable-extensions","--no-first-run",
             "--no-default-browser-check","--user-data-dir="+str(work/"profile"),"--dump-dom",page.as_uri()]
    result=subprocess.run(command,env=env,capture_output=True,text=True,timeout=45,check=True)
    parser=Text();parser.feed(result.stdout);actual=json.loads("".join(parser.text).strip())
    expected=json.loads(subprocess.check_output(["/usr/bin/sandbox-exec","-p","(version 1)(allow default)(deny network*)",
                   "node",str(ROOT/"check-node.mjs"),str(owned)],env=env,text=True,timeout=30))
    if actual!=expected:raise ValueError("browser and Node ABI contract differ")
    print(json.dumps(actual,sort_keys=True))

if __name__=="__main__":main()
