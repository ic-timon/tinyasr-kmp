#!/usr/bin/env python3
"""Safe project test entry: isolate browser and Toolchain bootstrap caches."""
import os
import subprocess
import sys
import unicodedata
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


def login_home():
    # POSIX HOME can intentionally be overridden for an isolated run.
    # Also reject the account's conventional user cache, not just the
    # effective environment's default. Windows remains host-unverified.
    if os.name == "posix":
        import pwd
        return Path(pwd.getpwuid(os.getuid()).pw_dir)
    return Path.home()


def cache_realpath(path):
    # Python 3.14's ALLOW_MISSING permits truly absent components but
    # surfaces all other filesystem errors, including cycles and denial.
    # Path.resolve(strict=False) can silently leave an unresolved loop.
    try:
        return Path(os.path.realpath(path, strict=os.path.ALLOW_MISSING))
    except (AttributeError, OSError, RuntimeError) as error:
        raise ValueError("cannot safely resolve bootstrap cache location (Python 3.14 required)") from error


def cache_spelling(path):
    # Darwin volumes may equate both case and canonical Unicode spellings.
    # Normalize conservatively even when the volume distinguishes them.
    if sys.platform == "darwin":
        decomposed = unicodedata.normalize("NFD", str(path))
        return Path(unicodedata.normalize("NFD", decomposed.casefold()))
    return path


def cache_identity(path):
    try:
        info = path.stat()
        return info.st_dev, info.st_ino
    except FileNotFoundError:
        return None
    except (OSError, RuntimeError) as error:
        raise ValueError("cannot safely inspect bootstrap cache location") from error


def cache_ancestry(path):
    return {value for part in (path, *path.parents) if (value := cache_identity(part)) is not None}


def reject_vendor_default(path, environ):
    # Even an explicit option must not select the wrapper's normal user
    # bootstrap location or a parent/child of that location. Compare both
    # lexical candidates and resolved physical targets of user-cache links.
    try:
        account = login_home()
    except (OSError, RuntimeError, KeyError) as error:
        raise ValueError("cannot determine account home for bootstrap cache exclusion") from error
    homes = {account, Path(environ.get("HOME") or account)}
    defaults = [home / suffix for home in homes for suffix in
                ("Library/Caches/JetBrains/Kotlin/cli", ".cache/JetBrains/Kotlin/cli")]
    local = environ.get("LOCALAPPDATA")
    if local:
        defaults.append(Path(local) / "JetBrains/Kotlin/cli")
    lexical_defaults = {Path(os.path.abspath(default)) for default in defaults}
    physical_defaults = {cache_realpath(default) for default in lexical_defaults}
    physical_path = cache_realpath(path)
    actuals = {cache_spelling(p) for p in (Path(os.path.abspath(path)), physical_path)}
    candidates = {cache_spelling(p) for p in lexical_defaults | physical_defaults}
    if any(actual.is_relative_to(default) or default.is_relative_to(actual)
           for actual in actuals for default in candidates):
        raise ValueError("explicit bootstrap cache must not select the user default cache")
    # Existing directories may have additional filesystem aliases. Compare
    # endpoint identity with the other path's ancestry, never merely their
    # shared ancestors. Missing destinations are allowed.
    actual_id = cache_identity(physical_path)
    actual_ancestry = cache_ancestry(physical_path)
    for default in physical_defaults:
        default_id = cache_identity(default)
        if ((default_id is not None and default_id in actual_ancestry)
                or (actual_id is not None and actual_id in cache_ancestry(default))):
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
        # Preserve an explicitly supplied prior isolated cache. Do not create
        # it here; the pinned wrapper owns its own bootstrap layout.
        result[BOOTSTRAP] = explicit
    else:
        bootstrap = checked_directory(cache / "kotlin-bootstrap")
        paths[BOOTSTRAP] = bootstrap
    # Either selected path could be the physical target of a vendor-default
    # alias, including a dangling alias to the not-yet-created project cache.
    reject_vendor_default(bootstrap, environ)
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
