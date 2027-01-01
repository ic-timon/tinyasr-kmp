# Embedded Apple WebKit prototype — blocked under isolation

Related #40. This is a branch-only test helper, not Safari or an Apple
WebKit SDK compatibility pass. The prior exact #140 Chromium fixture
(only Latin/VAD/LID and English PCM) is used unchanged: fixed private
Kotlin/Wasm linked app and approved non-release upstream ABI10 Wasm.
No model download, browser installation, or release change.

Compile with installed Xcode 27.2 in a fresh private scratch directory:

```sh
d=$(mktemp -d /private/tmp/tinyasr-webkit.XXXXXX)
mkdir -m 700 "$d/home" "$d/tmp" "$d/cache"
env HOME="$d/home" TMPDIR="$d/tmp" CLANG_MODULE_CACHE_PATH="$d/cache" \
  swiftc -module-cache-path "$d/cache" -framework AppKit -framework WebKit \
  spikes/g5-04-webkit/main.swift -o "$d/probe"
# Only pass the existing exact #140 private browser-checked asset directory.
PYTHONDONTWRITEBYTECODE=1 python3 spikes/g5-04-webkit/check.py "$fixture" "$d"
```

The helper creates no window, prohibits application activation, selects
nonPersistent WKWebsiteDataStore before WKWebView initialization,
denies media-capture permission, and restricts main-frame navigation
to the exact loopback URL. The server binds only 127.0.0.1, checks
exact fixture hashes and serves an explicit allowlist with same-origin
script/worker/connect CSP and no media/frame loads. The helper uses
private HOME/TMPDIR/cache and loopback-only sandbox-exec, never Safari
or personal browser settings. The application page distinguishes linked
Kotlin module import/instantiation rejection from subsequent SDK
receipt failure; any pass must include exactly 17 FILE/LIVE units,
same-mode Auto/exact assertions from the original compiled app, and
exactly one request for each of the three selected packed assets.

Actual observation on macOS ARM64 Xcode27.2, app.wasm SHA256
96dd6c21f7b559da2d8571e25454b412158320a774b0c2f63e33b64b974defec:
native helper compiled successfully. Default managed sandbox rejected
the nested sandbox (sandbox_apply: Operation not permitted). One
explicitly isolated loopback-only invocation of the compiled helper
under sandbox-exec returned the sanitized category
`navigation-failed`, with zero HTTP requests. The native navigation
failure error domain/code was not retained, so its precise cause is
unknown. No Kotlin app import/instantiation, Worker or ASR inference
occurred. No device/media API accessed. Stopped; do not disable
sandbox, enable Safari automation, launch personal Safari or repeat
without suitable approved isolation. This does not establish whether
WebKit supports the actual Kotlin/Wasm application. The subsequent
read-only hash pin check covered all 15 exact fixture payload/scripts;
a model-free changed-byte/symlink negative test passed. The helper
is intentionally not a production or release gate.
