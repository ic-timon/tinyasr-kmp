#!/usr/bin/env python3
"""Safe project test entry: isolate browser and Toolchain bootstrap caches."""
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BOOTSTRAP = "KOTLIN_CLI_BOOTSTRAP_CACHE_DIR"
HELP = """Usage: python3 scripts/test-project.py [Kotlin Toolchain test options]

Defaults to -p jvm. For example:
  python3 scripts/test-project.py -p jvm -p macosArm64
  python3 scripts/test-project.py -p jvm --build-dir=/path/to/build

The test entry isolates browser, npm, XDG and default Toolchain bootstrap
caches in .test-cache/. An explicit absolute isolated
KOTLIN_CLI_BOOTSTRAP_CACHE_DIR may select a prior pinned cache.
-h / --help shows this local help without creating caches or running Toolchain.
Other arguments are passed unchanged to the pinned wrapper's test command.
"""


def checked_directory(path):
    """Check a trusted workspace path without redirecting through links."""
    if not path.is_absolute() or ".." in path.parts:
        raise ValueError("test cache must be an absolute path without parent traversal")
    # macOS itself aliases /tmp and /var to their physical system paths;
    # prior project-owned /tmp caches use these exact standard aliases.
    # No user-created or nested symlink/junction is accepted.
    for part in (*reversed(path.parents), path):
        if part.is_symlink() or getattr(part, "is_junction", lambda: False)():
            if not (sys.platform == "darwin" and part in (Path("/tmp"), Path("/var"))
                    and part.resolve() == Path("/private") / part.name):
                raise ValueError("test cache must not traverse a symlink or junction")
        if part.exists() and not part.is_dir():
            raise ValueError("test cache path is not a directory")
    return path


def reject_vendor_default(path, environ):
    # Even an explicit option must not select the wrapper's normal user
    # bootstrap location or a parent/child of that location.
    home = Path(environ.get("HOME") or Path.home()).resolve()
    defaults = [home / "Library/Caches/JetBrains/Kotlin/cli",
                home / ".cache/JetBrains/Kotlin/cli"]
    local = environ.get("LOCALAPPDATA")
    if local:
        defaults.append(Path(local).resolve() / "JetBrains/Kotlin/cli")
    actual = path.resolve()
    # Darwin volumes can be case-insensitive; reject case variants
    # conservatively even on a case-sensitive volume.
    if sys.platform == "darwin":
        actual = Path(str(actual).casefold())
        defaults = [Path(str(default).casefold()) for default in defaults]
    if any(actual.is_relative_to(default) or default.is_relative_to(actual) for default in defaults):
        raise ValueError("explicit bootstrap cache must not select the user default cache")


def test_environment(root, environ):
    cache = checked_directory(root / ".test-cache")
    dirs = {
        "PLAYWRIGHT_BROWSERS_PATH": "playwright",
        "npm_config_cache": "npm",
        "XDG_CACHE_HOME": "xdg",
    }
    result = dict(environ)
    paths = {variable: checked_directory(cache / name) for variable, name in dirs.items()}
    explicit = environ.get(BOOTSTRAP)
    if explicit:
        bootstrap = checked_directory(Path(explicit))
        reject_vendor_default(bootstrap, environ)
        # Preserve an explicitly supplied prior isolated cache. Do not create
        # it here; the pinned wrapper owns its own bootstrap layout.
        result[BOOTSTRAP] = explicit
    else:
        paths[BOOTSTRAP] = checked_directory(cache / "kotlin-bootstrap")
    # No filesystem writes until every cache path passed validation.
    cache.mkdir(exist_ok=True)
    for variable, path in paths.items():
        path.mkdir(exist_ok=True)
        result[variable] = str(path.resolve())
    result["PLAYWRIGHT_SKIP_BROWSER_GC"] = "1"
    return result


def main():
    args = sys.argv[1:] or ["-p", "jvm"]
    if any(arg in ("-h", "--help") for arg in args):
        print(HELP, end="")
        return 0
    try:
        env = test_environment(ROOT, os.environ)
    except ValueError as error:
        print(f"Unsafe test cache: {error}", file=sys.stderr)
        return 2
    print(f"Isolated Playwright browser cache: {env['PLAYWRIGHT_BROWSERS_PATH']}", flush=True)
    print("PLAYWRIGHT_SKIP_BROWSER_GC=1", flush=True)
    print(f"Isolated Kotlin bootstrap cache: {env[BOOTSTRAP]}", flush=True)
    wrapper = ROOT / ("kotlin.bat" if os.name == "nt" else "kotlin")
    # The original official wrapper remains untouched. Windows delegation
    # is a candidate; only the POSIX entry has been executed in G0.
    return subprocess.call([str(wrapper), "test", *args], cwd=ROOT, env=env)


if __name__ == "__main__":
    raise SystemExit(main())
