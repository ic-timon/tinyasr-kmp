#!/usr/bin/env python3
"""Safe project test entry: Playwright never uses the user's shared cache."""
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def test_environment(root, environ):
    cache = root / ".test-cache"
    # Reject links even if someone tried to point this project's cache at
    # their shared browser installation; never delete or overwrite a cache.
    if cache.is_symlink():
        raise ValueError("project test cache must not be a symlink")
    cache.mkdir(exist_ok=True)
    dirs = {
        "PLAYWRIGHT_BROWSERS_PATH": "playwright",
        "npm_config_cache": "npm",
        "XDG_CACHE_HOME": "xdg",
    }
    result = dict(environ)
    for variable, name in dirs.items():
        path = cache / name
        if path.is_symlink():
            raise ValueError(f"project test cache must not be a symlink: {name}")
        path.mkdir(exist_ok=True)
        result[variable] = str(path.resolve())
    result["PLAYWRIGHT_SKIP_BROWSER_GC"] = "1"
    return result


def main():
    args = sys.argv[1:] or ["-p", "jvm"]
    env = test_environment(ROOT, os.environ)
    print(f"Isolated Playwright browser cache: {env['PLAYWRIGHT_BROWSERS_PATH']}", flush=True)
    print("PLAYWRIGHT_SKIP_BROWSER_GC=1", flush=True)
    wrapper = ROOT / ("kotlin.bat" if os.name == "nt" else "kotlin")
    # The original official wrapper remains untouched. Windows delegation
    # is a candidate; only the POSIX entry has been executed in G0.
    return subprocess.call([str(wrapper), "test", *args], cwd=ROOT, env=env)


if __name__ == "__main__":
    raise SystemExit(main())
