"""Deterministic CI admission/negative controls; no toolchain, device or model."""
import hashlib
import json
import os
import struct
import subprocess
import sys
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path
from unittest.mock import patch

import validate as v


def counts(n=2, *, aborted=0, skipped=0, failed=0):
    return "\n".join(f"[ {value} tests {label} ]" for label, value in
                     (("found", n), ("skipped", skipped), ("started", n-skipped),
                      ("aborted", aborted), ("successful", n-skipped-aborted-failed),
                      ("failed", failed)))


class ValidationTest(unittest.TestCase):
    def test_common_requires_real_all_pass_count(self):
        self.assertEqual(v.test_counts(counts()), 2)
        for output in ("", counts(0), counts(aborted=1), counts(skipped=1),
                       counts(failed=1), counts()+"\n"+counts()):
            with self.subTest(output=output), self.assertRaises(ValueError):
                v.test_counts(output)

    def test_common_projection_is_exact_common_sources_and_actual_bootstrap(self):
        with tempfile.TemporaryDirectory() as temp:
            project = Path(temp) / "common"
            v.common_graph(project, v.ROOT)
            for tree in ("src", "test"):
                original = v.ROOT / "tinyasr-kmp" / tree
                copied = project / "common" / tree
                files = {p.relative_to(original) for p in original.rglob("*") if p.is_file()}
                self.assertEqual(files, {p.relative_to(copied) for p in copied.rglob("*") if p.is_file()})
                for path in files:
                    self.assertEqual((original/path).read_bytes(), (copied/path).read_bytes())
            self.assertEqual((project/"common/src@jvm/BootstrapTarget.kt").read_bytes(),
                             (v.ROOT/"tinyasr-kmp/src@jvm/BootstrapTarget.kt").read_bytes())
            self.assertNotIn("plugins:", (project/"common/module.yaml").read_text())
            self.assertFalse((project/"common/src@jni").exists())
            self.assertIn("AsrException.Unsupported", (project/"common/src@jvm/NoRuntime.kt").read_text())
            self.assertFalse((project/"common/src@jvm/api").exists())
            self.assertEqual((project/"common/src@jvm/model/ModelFs.kt").read_bytes(),
                             (v.ROOT/"tinyasr-kmp/src@jvm/model/ModelFs.kt").read_bytes())

    def test_dirty_checkout_rejected_and_ignored_source_not_archived(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "repo"; root.mkdir()
            def git(*args):
                subprocess.run(["git", "-C", str(root), *args], check=True,
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            git("init")
            (root/"tracked.kt").write_text("old")
            (root/".gitignore").write_text("ignored.kt\n")
            git("add", ".")
            git("-c", "user.name=CI test", "-c", "user.email=ci-test@example.invalid",
                "commit", "-m", "fixture")
            v.require_clean_checkout(root)
            (root/"tracked.kt").write_text("changed")
            with self.assertRaisesRegex(ValueError, "dirty checkout"):
                v.require_clean_checkout(root)
            (root/"tracked.kt").write_text("old")
            (root/"new.kt").write_text("untracked")
            with self.assertRaisesRegex(ValueError, "dirty checkout"):
                v.require_clean_checkout(root)
            (root/"new.kt").unlink()
            (root/"ignored.kt").write_text("must not be copied")
            v.require_clean_checkout(root)
            with patch("validate.ROOT", root):
                snapshot = Path(temp) / "snapshot"
                v.git_snapshot(snapshot)
                self.assertEqual((snapshot/"tracked.kt").read_text(),"old")
                self.assertFalse((snapshot/"ignored.kt").exists())

    def test_missing_and_corrupted_models_fail(self):
        with tempfile.TemporaryDirectory() as temp:
            model = Path(temp)
            with self.assertRaisesRegex(ValueError, "missing"):
                v.verify_models(None)
            with self.assertRaisesRegex(ValueError, "missing"):
                v.verify_models(model)
            (model/v.MODELS[0]).write_bytes(b"invalid")
            with self.assertRaisesRegex(ValueError, "mismatch"):
                v.verify_models(model)

    def test_wrong_toolchain_and_pending_lane_fail(self):
        with patch("validate.platform.python_version", return_value="0.0.0"):
            with self.assertRaisesRegex(ValueError, "Python pin"):
                v.preflight("common-jvm", {})
        result = subprocess.run([sys.executable, str(v.ROOT/"ci/validate.py"),
                                 "pending", "--work", "/tmp/unused-pending", "--target",
                                 "android-device"], capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("BLOCKED android-device", result.stdout)

    def test_receipt_prevents_missing_or_stale_success(self):
        with tempfile.TemporaryDirectory() as temp:
            work = Path(temp)
            jar = work / "producer-build" / v.JAR
            jar.parent.mkdir(parents=True)
            jar.write_bytes(b"first")
            with patch("validate.head_sha", return_value="test-head"), patch("validate.job_key", return_value="test-key"):
                with self.assertRaisesRegex(ValueError, "did not pass"):
                    v.require_receipt(work, "compile")
                receipt = v.stage_receipt(work, "compile")
                (work/"compile.json").write_text(json.dumps(receipt))
                v.require_receipt(work, "compile")
                with patch("validate.head_sha", return_value="changed-head"):
                    with self.assertRaisesRegex(ValueError, "stale/damaged"):
                        v.require_receipt(work, "compile")
                jar.write_bytes(b"other")
                with self.assertRaisesRegex(ValueError, "stale/damaged"):
                    v.require_receipt(work, "compile")

    def test_exact_jar_structure_attestation_and_negative_controls(self):
        # Synthetic header/manifest only; actual native check is independently
        # linked by artifact gate. No synthetic archive is ever executed.
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            resources = root / "resources"; resources.mkdir()
            archive = root / "archive"; archive.mkdir()
            (archive/"libtinyasr.a").write_bytes(b"fixture archive")
            h = v.digest(archive/"libtinyasr.a")
            lib = struct.pack("<IIII", 0xfeedfacf, 0x0100000c, 0, 6)
            (resources/"libtinyasr-jni.dylib").write_bytes(lib)
            manifest = ("format=1\nplatform=macos-arm64\nabi=10\nsize=16\nsha256=" +
                        hashlib.sha256(lib).hexdigest()+"\narchiveKey=test-key\narchiveSha256="+h+"\n").encode()
            (resources/"manifest.txt").write_bytes(manifest)
            (root/"native-build").mkdir()
            (root/"native-build/archive-attestations.json").write_text(json.dumps(
                {"archives":{"test-key":{"target":"macos-arm64","archive":{"sha256":h,
                                                                         "size":15}}}}))
            def make(name, entries):
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    with zipfile.ZipFile(root/name, "x") as jar:
                        for path, data in entries:
                            jar.writestr(path, data)
                return root/name
            base = [(v.PREFIX+"manifest.txt", manifest), (v.PREFIX+"libtinyasr-jni.dylib", lib)]
            with patch("validate.ROOT", root):
                self.assertEqual(v.inspect_jar(make("good.jar", base), resources, archive)["archive_key"], "test-key")
                for name, entries in (("missing",base[:1]),
                                      ("duplicate",base+[base[0]]),
                                      ("corrupt",base[:1]+[(base[1][0],b"bad")]),
                                      ("foreign",base+[("foo.tzf",b"x")]),
                                      ("extra-dylib",base+[("foreign/libtinyasr-jni.dylib",lib)]),
                                      ("test-binding",base+[("top/aporia/tinyasr/internal/jni/JniTestBindings.class",b"x")]),
                                      ("traversal",base+[("../escape",b"x")])):
                    with self.subTest(name=name), self.assertRaises(ValueError):
                        v.inspect_jar(make(name+".jar", entries), resources, archive)
                forged = manifest.replace(b"test-key", b"bad-key")
                (resources/"manifest.txt").write_bytes(forged)
                with self.assertRaisesRegex(ValueError, "unattested"):
                    v.inspect_jar(make("unattested.jar", [(base[0][0],forged),base[1]]), resources, archive)

    def test_workflow_pins_and_trust_invariants(self):
        files = list((v.ROOT/".github/workflows").glob("*.yml"))
        self.assertTrue(files)
        import re
        for path in files:
            text = path.read_text()
            self.assertIn("permissions:\n  contents: read", text)
            self.assertNotIn("pull_request_target:", text)
            for item, sha in re.findall(r"uses: ([\w-]+/[\w-]+)@([^\s#]+)", text):
                self.assertEqual(v.MATRIX["actions"].get(item), sha)
            self.assertNotIn("actions/cache@", text)
            self.assertNotIn("upload-artifact@", text)
            self.assertNotIn("secrets.", text)
            self.assertNotIn("self-hosted", text)
        common = (v.ROOT/".github/workflows/common-validation.yml").read_text()
        macos = (v.ROOT/".github/workflows/macos-lane.yml").read_text()
        trusted = (v.ROOT/".github/workflows/trusted-validation.yml").read_text()
        self.assertNotIn("fetch-models", common)
        self.assertEqual(common.count("runs-on:"),1)
        self.assertIn("runs-on: ubuntu-24.04", common)
        self.assertIn("python3 -m unittest discover -s spikes/g2-06-android-runtime -p 'test_*.py' -v",common)
        self.assertIn("python3 spikes/g2-06-android-runtime/test-reference-v2.py --synthetic-header",common)
        self.assertIn("python3 ci/validate.py common-test",common)
        self.assertNotIn("test-reference-v2.py --header",common)
        self.assertNotIn("curl ",common)
        self.assertNotIn("apt-get",common)
        self.assertNotIn("pull_request:", trusted)
        # Only known unrelated informational docs and optional model packs
        # are ignored on automatic push; future unknown paths still run.
        ignored = trusted.split("    paths-ignore:\n",1)[1].split("  workflow_dispatch:",1)[0]
        self.assertEqual(set(re.findall(r"^      - '([^']+)'$",ignored,re.M)),{
            "README.md","ROADMAP.md","CONTRIBUTING.md","docs/status.md",
            "docs/platform-matrix.md","model-packs/**"})
        guard = "toJSON(github.event.repository.private) == 'false'"
        self.assertEqual(common.count(guard), 1)
        self.assertEqual(macos.count(guard), 1)
        self.assertEqual(trusted.count(guard), 3)
        self.assertNotIn("ci/g6-01-validation-matrix", trusted)
        self.assertIn("github.ref == 'refs/heads/main'", macos)
        self.assertIn("github.event.inputs.inference == 'true'", macos)


if __name__ == "__main__":
    unittest.main()
