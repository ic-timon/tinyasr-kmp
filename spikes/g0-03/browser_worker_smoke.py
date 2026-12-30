#!/usr/bin/env python3
"""Extract only the two published fixture assets and exercise a real browser Worker."""
import argparse
import http.server
import functools
import subprocess
import tempfile
import threading
import zipfile
from urllib.parse import urlsplit, parse_qs
from pathlib import Path
from verify_publication import unique_object
from package_adapters import digest, digest_map, exact_object, VERSION, WEB

ASSETS = ("g0worker/worker.js", "g0worker/g0stub.wasm")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path, help="Published assets JAR, or verified extracted assets directory")
    parser.add_argument("--chrome", type=Path, required=True)
    parser.add_argument("--work", type=Path, required=True)
    args = parser.parse_args()
    args.work.mkdir(parents=True, exist_ok=True)
    root = Path(tempfile.mkdtemp(prefix="browser-", dir=args.work))
    www = root / "www"
    www.mkdir()
    if args.jar.is_dir():
        import json, hashlib
        manifest = json.loads((args.jar / "web-assets.json").read_text(), object_pairs_hook=unique_object)
        exact_object(manifest, {"version", "coordinate", "jar_sha256", "files"}, "Web asset manifest")
        if manifest["version"] != VERSION or manifest["coordinate"] != f"org.tinyasr.g0spike:{WEB}:{VERSION}" or not digest(manifest["jar_sha256"]):
            raise ValueError("invalid Web asset coordinate/digest")
        digest_map(manifest["files"], ASSETS, "extracted asset map")
        for asset in ASSETS:
            data = (args.jar / asset).read_bytes()
            if hashlib.sha256(data).hexdigest() != manifest["files"][asset]:
                raise ValueError("asset digest mismatch")
            path = www / asset
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    else:
        with zipfile.ZipFile(args.jar) as archive:
            for asset in ASSETS:
                path = www / asset
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(archive.read(asset))
    (www / "index.html").write_text("""<!doctype html><meta charset="utf-8">
<body data-state="pending">pending<script>
const worker = new Worker("./g0worker/worker.js");
worker.onmessage = e => {
  document.body.dataset.state = e.data === 42 ? "pass" : "fail";
  document.body.textContent = "Browser Worker returned " + e.data;
  fetch("/result?value=" + encodeURIComponent(e.data));
  worker.terminate();
};
worker.onerror = e => {
  document.body.dataset.state = "fail";
  document.body.textContent = String(e.message);
  fetch("/result?error=" + encodeURIComponent(e.message));
};
worker.postMessage("start");
</script></body>""")
    complete = threading.Event()
    outcome = {}

    class Handler(http.server.SimpleHTTPRequestHandler):
        def do_GET(self):
            request = urlsplit(self.path)
            if request.path == "/result":
                outcome.update(parse_qs(request.query))
                self.send_response(204)
                self.end_headers()
                complete.set()
            elif request.path == "/favicon.ico":
                self.send_response(204)
                self.end_headers()
            else:
                super().do_GET()

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0),
        functools.partial(Handler, directory=str(www)))
    task = threading.Thread(target=server.serve_forever, daemon=True)
    task.start()
    process = None
    try:
        url = f"http://127.0.0.1:{server.server_port}/"
        cmd = [str(args.chrome), "--headless=new", "--disable-gpu",
               "--no-first-run", "--disable-background-networking", "--disable-sync",
               "--disable-component-update", "--disable-default-apps",
               f"--user-data-dir={root / 'profile'}", "--remote-debugging-port=0", url]
        with (root/"chrome.stdout").open("w") as out, (root/"chrome.stderr").open("w") as err:
            process = subprocess.Popen(cmd, stdout=out, stderr=err)
            if not complete.wait(timeout=30):
                raise SystemExit("Browser Worker did not report a result in 30 seconds")
            if outcome != {"value": ["42"]}:
                raise SystemExit(f"Browser Worker failed: {outcome}")
            print("PASS: browser loaded both published assets from loopback HTTP and Worker returned 42")
    finally:
        if process is not None and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=10)
        server.shutdown()
        server.server_close()
        task.join()



if __name__ == "__main__":
    main()
