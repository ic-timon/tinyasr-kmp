#!/usr/bin/env python3
"""G6-01 rolling validation, separate model-free/build/artifact/inference gates.

Only explicit local paths; no global tool installs, remote publication, or
device/browser access. The opt-in fetch commands use locked public sources.
"""
import argparse
import hashlib
import json
import os
import platform
import re
import shutil
import stat
import struct
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path

import archive_diagnostics

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / "toolchain.lock.json").read_text())
UPSTREAM = json.loads((ROOT / "upstream.lock").read_text())
MATRIX = json.loads((ROOT / "ci/matrix.json").read_text())
MODELS = ("en-es-it-pt.tzf.gz", "zh.tzf.gz", "yue.tzf.gz", "silero_vad.onnx.gz",
          "tinylid.bin.gz", "tinypar.tpar.gz")
PREFIX = "tinyasr/runtime/macos-arm64/"
JAR = "tasks/_tinyasr-kmp_jarJvm/tinyasr-kmp-jvm.jar"
NATIVE = "tasks/_tinyasr-kmp_nativeMacArm64@tinyasr-build/native"
RESOURCES = "tasks/_tinyasr-kmp_packageJvm@tinyasr-build/resources/" + PREFIX


def need(ok, message):
    if not ok:
        raise ValueError(message)


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def run(args, *, cwd=ROOT, env=None, capture=False):
    print("+", " ".join(map(str, args)), flush=True)
    if capture:
        return subprocess.check_output(args, cwd=cwd, env=env, text=True, stderr=subprocess.STDOUT)
    subprocess.run(args, cwd=cwd, env=env, check=True)


def summary(message):
    print(message, flush=True)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
            f.write(message + "\n\n")


def identity(path, expected):
    need(path.is_file() and not path.is_symlink(), "missing/unsafe input: " + path.name)
    need(path.stat().st_size == expected["size"] and digest(path) == expected["sha256"],
         "pinned byte mismatch: " + path.name)


def write_new(path, value):
    with path.open("x", encoding="utf-8") as f:
        f.write(value)


def new_dir(path):
    path.mkdir(parents=True, exist_ok=False)
    return path


def job_key(lane):
    h = hashlib.sha256()
    for p in ("ci/matrix.json", "ci/validate.py", "toolchain.lock.json",
              "upstream.lock", "rust-toolchain.toml", "kotlin", "kotlin.bat",
              "tinyasr-kmp/module.yaml", "native-build/archive-attestations.json"):
        h.update(p.encode() + b"\0" + (ROOT / p).read_bytes() + b"\0")
    h.update(json.dumps([lane, platform.system(), platform.machine(), platform.release(),
                         os.environ.get("ImageOS"), os.environ.get("ImageVersion")]).encode())
    return h.hexdigest()


def env_for(work, lane, local_cache=None):
    # No default user.home/Maven/npm/browser caches. Explicit prior scratch
    # cache is allowed only on local runs, never restored in GitHub.
    need(not work.is_symlink(), "work must not be symlink")
    work.mkdir(parents=True, exist_ok=True)
    key = job_key(lane)
    caches = work / "cache" / key
    caches.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ)
    for key_name in ("KOTLIN_CLI_DOWNLOAD_ROOT", "KOTLIN_CLI_JRE_DOWNLOAD_ROOT",
                     "KOTLIN_CLI_JAVA_HOME", "KOTLIN_CLI_WRAPPER_ALWAYS_USE_INTRINSIC_VERSION",
                     "TINYASR_JNI_TEST_LIBRARY", "TINYASR_TEST_FIXTURES",
                     "TINYASR_JVM_CHECK_FIXTURES", "TINYASR_JVM_CHECK_REFERENCE",
                     "TINYASR_JVM_CHECK_NEGATIVE_JARS"):
        env.pop(key_name, None)
    home, maven = caches / "home", work / "maven"
    home.mkdir(exist_ok=True); maven.mkdir(exist_ok=True)
    env["KOTLIN_CLI_JAVA_OPTIONS"] = f"-Duser.home={home} -Dmaven.repo.local={maven}"
    env["KOTLIN_CLI_BOOTSTRAP_CACHE_DIR"] = str(caches / "bootstrap")
    env["KONAN_DATA_DIR"] = str(caches / "konan")
    env["PLAYWRIGHT_BROWSERS_PATH"] = str(caches / "browser")
    env["PLAYWRIGHT_SKIP_BROWSER_GC"] = "1"
    env["KOTLIN_CLI_NO_WELCOME_BANNER"] = "1"
    env["GRADLE_USER_HOME"] = str(caches / "gradle")
    env["KOTLIN_SHARED_CACHE_DIR"] = str(caches / "shared")
    if local_cache:
        need(not os.environ.get("GITHUB_ACTIONS"), "no restored cache in CI")
        # Caller supplies an already isolated prior scratch cache.
        need(local_cache.is_dir() and local_cache.resolve().is_relative_to(Path("/tmp").resolve()),
             "local cache must be dedicated prior /tmp scratch")
        env["KOTLIN_SHARED_CACHE_DIR"] = str(local_cache)
        # Reuse only the explicitly configured older scratch wrapper cache.
        bootstrap = Path(os.environ.get("KOTLIN_CLI_BOOTSTRAP_CACHE_DIR", ""))
        need(bootstrap.is_dir() and bootstrap.resolve().is_relative_to(Path("/tmp").resolve()),
             "local wrapper cache must be dedicated prior /tmp scratch")
        env["KOTLIN_CLI_BOOTSTRAP_CACHE_DIR"] = str(bootstrap)
    summary(f"Local cache identity {lane}: {key}; no persistent Actions cache/artifact.")
    return env


def cli(project, env, *args):
    return [str(project / "kotlin"), "--shared-cache-dir=" + env["KOTLIN_SHARED_CACHE_DIR"], *args]


def preflight(lane, env):
    need(platform.python_version() == MATRIX["python"] == LOCK["host_validated"]["python"],
         "BLOCKED exact Python pin unavailable")
    need("JAVA_HOME" in env, "BLOCKED JAVA_HOME missing")
    java = run([str(Path(env["JAVA_HOME"]) / "bin/java"), "-version"], capture=True)
    need("Temurin-" + MATRIX["jdk_build"] in java and 'version "21.0.12"' in java,
         "BLOCKED exact Temurin JDK unavailable")
    print(java.strip())
    run([sys.executable, "scripts/verify-toolchain-lock.py"], env=env)
    if lane == "macos-jvm":
        need(platform.system() == "Darwin" and platform.machine() == "arm64"
             and platform.mac_ver()[0].split(".")[0] == "27",
             "BLOCKED Mac arm64 macOS 27 required (no substitute host)")
        xcode = run(["xcodebuild", "-version"], env=env, capture=True).strip()
        need(xcode == "Xcode 27.2\nBuild version 27B52", "BLOCKED exact Xcode pin unavailable")
        print(xcode)
        rust = Path(env.get("TINYASR_RUST_TOOLCHAIN_DIR", ""))
        need((rust / "bin/rustc").is_file(), "BLOCKED pinned Rust toolchain path required")
        # Native builder verifies compiler/Cargo versions, full target bytes,
        # actual linker/sdk fingerprints and independent expected archive hash.
        print(run([str(rust / "bin/rustc"), "-Vv"], env=env, capture=True).strip())
    summary(f"Host {platform.system()} {platform.mac_ver()[0] or platform.release()} "
            f"{platform.machine()}; image {os.environ.get('ImageOS','local')}/"
            f"{os.environ.get('ImageVersion','local')}; Python {platform.python_version()}, "
            f"Temurin {MATRIX['jdk_build']}, Kotlin CLI {LOCK['kotlin_toolchain']['version']}, "
            f"Kotlin {LOCK['kotlin']}.")


def common_graph(project, source):
    new_dir(project)
    module = new_dir(project / "common")
    for name in ("src", "test"):
        shutil.copytree(source / "tinyasr-kmp" / name, module / name)
    # The only expect/actual common bootstrap seam uses the actual checked-in
    # JVM declaration, not a fabricated transport or copied JNI implementation.
    new_dir(module / "src@jvm")
    shutil.copy2(source / "tinyasr-kmp/src@jvm/BootstrapTarget.kt", module / "src@jvm")
    shutil.copytree(source / "tinyasr-kmp/src@jvm/model", module / "src@jvm/model")
    # Shared JVM/Android JDK inflater has no JNI dependency.
    shutil.copy2(source / "tinyasr-kmp/src@jni/RawInflater.kt", module / "src@jvm/model")
    # Model-free common graph deliberately does not package/load native
    # runtime. Explicit unsupported actual is generated only in scratch.
    write_new(module / "src@jvm/NoRuntime.kt",
              "package io.github.ictimon.tinyasr\ninternal actual fun openLocalModel(roles: LocalRoles): PlatformModel = "
              "throw AsrException.Unsupported(\"model-free common test projection\")\n")
    original = (source / "tinyasr-kmp/module.yaml").read_text()
    deps = re.search(r"^dependencies:\n(?:  .*\n)+test-dependencies:\n(?:  .*\n)+", original, re.M)
    need(deps, "common dependency schema changed: review projection")
    write_new(module / "module.yaml", "product:\n  type: kmp/lib\n  platforms: [jvm]\n"
              + deps.group() + "settings:\n  kotlin:\n    version: " + LOCK["kotlin"]
              + "\n  jvm:\n    jdk:\n      version: 21\n      selectionMode: javaHome\n    release: 21\n")
    write_new(project / "project.yaml", "modules:\n  - common\n")
    shutil.copy2(source / "kotlin", project / "kotlin")
    new_dir(project / "scripts")
    shutil.copy2(source / "scripts/test-project.py", project / "scripts")


def test_counts(output):
    counts = {}
    for n, label in re.findall(r"^\[\s*(\d+) tests (found|skipped|started|aborted|successful|failed)\s*\]$", output, re.M):
        need(label not in counts, "ambiguous test summary")
        counts[label] = int(n)
    need(len(counts) == 6 and counts["found"] > 0 and
         counts["found"] == counts["started"] == counts["successful"] and
         counts["skipped"] == counts["aborted"] == counts["failed"] == 0,
         "commonTest must actually execute all tests (no skipped/aborted/empty green)")
    return counts["successful"]


def common_test(work, env):
    preflight("common-jvm", env)
    source = work / "common-source"
    git_snapshot(source)
    project = work / "common-project"
    common_graph(project, source)
    output = run([sys.executable, "scripts/test-project.py", "-p", "jvm",
                  "--build-dir=" + str(work / "common-build")], cwd=project, env=env, capture=True)
    print(output)
    count = test_counts(output)
    summary(f"PASS commonTest: {count} actual common JVM tests; no native ASR, compile/artifact or inference claim.")


def require_clean_checkout(root=ROOT):
    # Reject relevant untracked and any tracked change; do not copy ignored
    # worktree content either. All source/test snapshots use git archive HEAD.
    status = run(["git", "status", "--porcelain=v1", "--untracked-files=all"],
                 cwd=root, capture=True)
    need(not status.strip(), "BLOCKED dirty checkout (tracked/untracked changes); commit or use clean checkout")


def head_sha():
    return run(["git", "rev-parse", "HEAD"], capture=True).strip()


def stage_receipt(work, stage, *, artifact_sha=None):
    jar = work / "producer-build" / JAR
    need(jar.is_file() and not jar.is_symlink(), "missing production artifact")
    receipt = {"stage": stage, "head": head_sha(), "key": job_key("macos-jvm"),
               "jar_sha256": digest(jar)}
    if artifact_sha is not None:
        need(artifact_sha == receipt["jar_sha256"], "artifact changed before receipt")
    return receipt


def unique_object(pairs):
    obj = {}
    for key, value in pairs:
        need(key not in obj, "duplicate receipt field")
        obj[key] = value
    return obj


def require_receipt(work, stage):
    path = work / (stage + ".json")
    need(path.is_file() and not path.is_symlink(), f"BLOCKED {stage} gate did not pass")
    expected = stage_receipt(work, stage)
    need(json.loads(path.read_text(), object_pairs_hook=unique_object) == expected,
         f"stale/damaged {stage} receipt or artifact; use fresh work root")


def git_snapshot(project):
    new_dir(project)
    p = subprocess.Popen(["git", "archive", "HEAD"], cwd=ROOT, stdout=subprocess.PIPE)
    try:
        subprocess.run(["tar", "-xf", "-", "-C", str(project)], stdin=p.stdout, check=True)
    finally:
        p.stdout.close()
        need(p.wait() == 0, "git archive failed")


def compile_macos(work, env, source):
    preflight("macos-jvm", env)
    need(source and source.is_dir(), "BLOCKED pinned native source checkout required")
    project = work / "producer"
    git_snapshot(project)
    run([sys.executable, "native-build/build.py", "prepare", "--source", str(source)],
        cwd=project, env=env)
    try:
        run(cli(project, env, "build", "-m", "tinyasr-kmp", "-p", "jvm",
                "--build-dir=" + str(work / "producer-build")), cwd=project, env=env)
    except (subprocess.CalledProcessError, OSError):
        # Diagnostics never turn an untrusted candidate into an attestation
        # or replace the failing compile. Invalid/missing data are not logged.
        try:
            line, probe, structure, own = archive_diagnostics.inspect_failure(work, NATIVE, UPSTREAM, own_detail=True)
            print("Native archive failure diagnostic: " + line, flush=True)
            print("Native archive probe-file diagnostic: " + probe, flush=True)
            if structure is None:
                print("Native archive structure diagnostic UNAVAILABLE (unsupported/invalid)", flush=True)
            else:
                print("Native archive structure diagnostic: " + structure, flush=True)
            if own is None:
                print("Native own-object diagnostic UNAVAILABLE (unsupported/invalid/nonunique)", flush=True)
            else:
                print("Native own-object diagnostic: " + own, flush=True)
        except Exception:
            try:
                print("Native archive failure diagnostic UNAVAILABLE (missing/invalid/unsafe)", flush=True)
            except OSError:
                pass
        raise
    write_new(work / "compile.json", json.dumps(stage_receipt(work, "compile")) + "\n")
    summary("PASS compile: actual production Amper JVM build and registered attested Rust/JNI link; no real inference.")


def inspect_jar(jar, resources, archive):
    attestations = json.loads((ROOT / "native-build/archive-attestations.json").read_text())["archives"]
    names = {PREFIX + "manifest.txt", PREFIX + "libtinyasr-jni.dylib"}
    need(jar.is_file() and not jar.is_symlink(), "production JAR missing")
    with zipfile.ZipFile(jar) as z:
        infos = z.infolist()
        paths = [i.filename for i in infos]
        need(len(paths) == len(set(paths)), "duplicate JAR entry")
        need(all(not i.flag_bits & 1 and not p.startswith("/") and "\\" not in p
                 and ".." not in p.split("/") and not stat.S_ISLNK(i.external_attr >> 16)
                 for p, i in zip(paths, infos)), "unsafe JAR entry")
        runtime = {p for p in paths if p.startswith("tinyasr/runtime/") and not p.endswith("/")}
        need(runtime == names, "wrong runtime resource set")
        need(not any((p.lower().endswith((".tzf", ".onnx", ".tpar", ".bin", ".a", ".so", ".dll", ".gz",
                                         ".jnilib", ".dylib", ".weights", ".model")) and p not in names)
                     or re.search(r"(?:^|/)(?:[^/]*Test|JniTestBindings)(?:\$[^/]*)?\.class$", p)
                     for p in paths), "unexpected weights/native/test payload in JAR")
        for name in names:
            expect = resources / Path(name).name
            need(expect.is_file() and not expect.is_symlink() and z.getinfo(name).file_size == expect.stat().st_size
                 and z.read(name) == expect.read_bytes(), "registered resource differs from JAR")
        pairs = [line.split("=", 1) for line in z.read(PREFIX + "manifest.txt").decode("ascii").splitlines()]
        need(all(len(pair) == 2 for pair in pairs), "bad runtime manifest")
        meta = dict(pairs)
        need(len(meta) == len(pairs) and set(meta) == {"format", "platform", "abi", "size", "sha256",
             "archiveKey", "archiveSha256"}, "bad runtime manifest keys")
        need(meta["format"] == "1" and meta["platform"] == "macos-arm64" and meta["abi"] == "10",
             "runtime platform/ABI mismatch")
        lib = resources / "libtinyasr-jni.dylib"
        need(meta["size"] == str(lib.stat().st_size) and meta["sha256"] == digest(lib),
             "runtime digest mismatch")
        with lib.open("rb") as f:
            head = f.read(16)
        need(len(head) == 16 and struct.unpack("<IIII", head)[:2] == (0xfeedfacf, 0x0100000c)
             and struct.unpack("<IIII", head)[3] == 6, "not thin arm64 Mach-O dylib")
        record = attestations.get(meta["archiveKey"])
        need(record and record["target"] == "macos-arm64" and
             record["archive"]["sha256"] == meta["archiveSha256"], "unattested archive")
        identity(archive / "libtinyasr.a", record["archive"])
    return {"jar_sha256": digest(jar), "jar_size": jar.stat().st_size,
            "dylib_sha256": meta["sha256"], "archive_key": meta["archiveKey"]}


def artifact(work, env):
    preflight("macos-jvm", env)
    require_receipt(work, "compile")
    build = work / "producer-build"
    checked = inspect_jar(build / JAR, build / RESOURCES, build / NATIVE)
    # Actual production adapter independently re-verifies attestation, native
    # link, exact exports/dependencies/signature and same resource bytes.
    run([sys.executable, "native-build/jvm-package.py", "--archive-dir", str(build / NATIVE),
         "--output", str((build / RESOURCES).parents[2])],
        cwd=work / "producer", env=env)
    write_new(work / "artifact.json", json.dumps(stage_receipt(
        work, "artifact", artifact_sha=checked["jar_sha256"])) + "\n")
    summary("PASS artifact: exact production JAR runtime resource/digest/ABI/attestation; " +
            json.dumps(checked, sort_keys=True) + "; no real inference.")


def verify_models(models):
    need(models and models.is_dir(), "BLOCKED missing explicit pinned model fixture directory")
    for name in MODELS:
        entry = UPSTREAM["models"]["runtime"]["models/" + name]
        need("verified_bytes" in entry, "unverified model forbidden")
        identity(models / name, entry["hf_lfs"])


def inference(work, env, models):
    preflight("macos-jvm", env)
    verify_models(models)
    require_receipt(work, "compile")
    require_receipt(work, "artifact")
    build = work / "producer-build"
    checked = inspect_jar(build / JAR, build / RESOURCES, build / NATIVE)
    # Test-only friend JAR uses the actual produced artifact, not producer
    # source. No publication command, no real distribution metadata claim.
    coordinate = work / "maven/org/tinyasr/g2check/tinyasr-kmp/0.0.1-g2-03"
    new_dir(coordinate)
    local_jar = coordinate / "tinyasr-kmp-0.0.1-g2-03.jar"
    shutil.copy2(build / JAR, local_jar)
    need(digest(local_jar) == checked["jar_sha256"], "consumer JAR digest differs")
    write_new(coordinate / "tinyasr-kmp-0.0.1-g2-03.pom",
              "<project><modelVersion>4.0.0</modelVersion><groupId>org.tinyasr.g2check</groupId>"
              "<artifactId>tinyasr-kmp</artifactId><version>0.0.1-g2-03</version>"
              "<packaging>jar</packaging></project>\n")
    source = work / "inference-source"
    git_snapshot(source)
    consumer = work / "consumer"
    shutil.copytree(source / "spikes/g2-03-consumer", consumer)
    shutil.copy2(source / "kotlin", consumer / "kotlin")
    module = consumer / "jvm-check/module.yaml"
    text = module.read_text()
    needle = f"    version: {LOCK['kotlin']}\n"
    need(text.count(needle) == 1, "consumer friend path schema changed")
    module.write_text(text.replace(needle, needle + "    freeCompilerArgs:\n      - " +
                                   json.dumps("-Xfriend-paths=" + str(local_jar)) + "\n"))
    run([sys.executable, "native-build/jni/prepare-smoke.py", "--models", str(models),
         "--output", str(work / "smoke")], cwd=source, env=env)
    reference = new_dir(work / "reference")
    for name in ("en", "zh", "yue", "silence", "en-repeat"):
        original = source / "spikes/g1-01/results" / (name + ".jsonl")
        shutil.copy2(original, reference)
        print("reference", name, digest(original))
    run([sys.executable, str(consumer / "prepare-negative-jars.py"), str(local_jar),
         str(work / "negative-jars")], env=env)
    # No Rust toolchain/path or device access in consumer. Runtime loader
    # chooses packaged library, and existing strict same-mode comparisons
    # must really run. Do not relax the committed C reference tolerances.
    consume_env = dict(env)
    for name in ("TINYASR_RUST_TOOLCHAIN_DIR", "RUSTUP_HOME", "CARGO_HOME",
                 "ANDROID_HOME", "ANDROID_SDK_ROOT", "ANDROID_NDK_HOME"):
        consume_env.pop(name, None)
    consume_env.update(TINYASR_JVM_CHECK_FIXTURES=str(work / "smoke"),
                       TINYASR_JVM_CHECK_REFERENCE=str(reference),
                       TINYASR_JVM_CHECK_NEGATIVE_JARS=str(work / "negative-jars"))
    # Keep the compiler/dependency tools but omit user's ~/.cargo/bin.
    consume_env["PATH"] = "/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin"
    need(shutil.which("cargo", path=consume_env["PATH"]) is None, "consumer PATH exposes Cargo")
    output = run(cli(consumer, consume_env, "run", "-m", "jvm-check", "-p", "jvm",
                     "--build-dir=" + str(work / "consumer-build")), cwd=consumer,
                 env=consume_env, capture=True)
    print(output)
    need(output.count("PASS source-free independent JVM consumer: internal transport/reference/lifecycle") == 1,
         "real inference did not finish (no success marker)")
    summary("PASS inference: actual packaged JVM JNI, five locked speech/silence cases, "
            "same-mode timed FILE/LIVE/LID reference, lifecycle and rejection controls; "
            "internal friend seam only; no public API/normal publication/device claim.")


def fetch_source(output):
    new_dir(output.parent) if not output.parent.exists() else None
    need(not output.exists(), "source fetch output already exists")
    repo = UPSTREAM["source"]["repository"]
    need(repo == "https://github.com/dkaraush/tinyasr", "unexpected upstream source")
    run(["git", "clone", "--no-checkout", "--filter=blob:none", repo + ".git", str(output)])
    run(["git", "-C", str(output), "sparse-checkout", "set", "--no-cone",
         "/Cargo.toml", "/LICENSE", "/README.md", "/src/", "/include/"])
    run(["git", "-C", str(output), "checkout", "--detach", UPSTREAM["source"]["commit"]])
    # prepare performs exact commit/tree and file byte verification later.


def fetch_models(output):
    new_dir(output)
    model = UPSTREAM["models"]
    need(model["repository"] == "https://huggingface.co/TelegramMessenger/TinyASR" and
         re.fullmatch("[0-9a-f]{40}", model["revision"]), "unexpected model origin")
    for name in MODELS:
        entry = model["runtime"]["models/" + name]
        want = entry["hf_lfs"]
        need("verified_bytes" in entry, "non-verified model entry")
        url = model["repository"] + "/resolve/" + model["revision"] + "/models/" + name
        target = output / name
        h = hashlib.sha256()
        size = 0
        with urllib.request.urlopen(url, timeout=60) as response, target.open("xb") as f:
            need(response.geturl().startswith("https://"), "insecure model redirect")
            while data := response.read(1024 * 1024):
                size += len(data)
                need(size <= want["size"], "model exceeds pinned length")
                h.update(data); f.write(data)
        need(size == want["size"] and h.hexdigest() == want["sha256"], "downloaded model digest mismatch")
        print("verified public model", name, size, h.hexdigest(), flush=True)
    verify_models(output)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("stage", choices=("common-test", "compile", "artifact", "inference",
                                     "fetch-source", "fetch-models", "pending"))
    p.add_argument("--work", type=Path, required=True)
    p.add_argument("--source", type=Path)
    p.add_argument("--models", type=Path)
    p.add_argument("--local-cache", type=Path)
    p.add_argument("--target")
    a = p.parse_args()
    try:
        if a.stage == "pending":
            lane = MATRIX["lanes"].get(a.target or "")
            need(lane is not None and lane["status"] != "enabled", "unknown/not pending target")
            raise ValueError(f"BLOCKED {a.target}: {lane['gate']} (no validated CI lane yet)")
        require_clean_checkout()
        if a.stage == "fetch-source":
            fetch_source(a.work.resolve())
        elif a.stage == "fetch-models":
            fetch_models(a.work.resolve())
        else:
            work = a.work.absolute()
            lane = "common-jvm" if a.stage == "common-test" else "macos-jvm"
            env = env_for(work, lane, a.local_cache)
            if a.stage == "common-test":
                common_test(work, env)
            elif a.stage == "compile":
                compile_macos(work, env, a.source)
            elif a.stage == "artifact":
                artifact(work, env)
            elif a.stage == "inference":
                inference(work, env, a.models)
        return 0
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError, zipfile.BadZipFile) as e:
        if isinstance(e, subprocess.CalledProcessError) and e.output:
            print(e.output, file=sys.stderr)
        summary(f"FAIL/BLOCKED {a.stage}: {e}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
