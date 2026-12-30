"""Synthetic failure diagnostics only; no executable native archive or devices."""
import contextlib
import copy
import hashlib
import io
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import archive_diagnostics as d
import validate as v


def fake_identity(tag):
    return {"size": len(tag), "sha256": hashlib.sha256(tag.encode()).hexdigest()}


def fixture(work):
    path = work / "producer-build" / v.NATIVE
    path.mkdir(parents=True)
    archive = path / "libtinyasr.a"
    archive.write_bytes(b"synthetic candidate, never executable")
    inputs = {
        "schema": 2, "target": "macos-arm64", "rust_target": "aarch64-apple-darwin",
        "abi": 10, "source_commit": "1"*40, "source_tree": "2"*40,
        "source_files": {name: fake_identity(name) for name in d.source_paths(v.UPSTREAM)},
        "builder": fake_identity("builder"), "upstream_lock": fake_identity("upstream"),
        "toolchain_lock": fake_identity("toolchain"), "rust_toolchain": fake_identity("rust"),
        "cargo_flags": d.CARGO_FLAGS, "rust_flags": d.RUST_FLAGS,
        "native_build_environment": d.BUILD_ENV, "android_api": None,
        "link_flags": ["Security", "CoreFoundation"],
        "tool_identity": {
            "rustc": "rustc 1.98.0 synthetic", "cargo": "cargo 1.98.0 synthetic",
            "rust_binaries": {name: fake_identity(name) for name in ("bin/rustc", "bin/cargo")},
            "rust_compiler_libraries": {"libSynthetic.dylib": fake_identity("compiler")},
            "rust_target_libraries": {"libsynthetic-00.rlib": fake_identity("target")},
        },
    }
    manifest = {
        "input_key": d.fingerprint(inputs), "inputs": inputs,
        "files": {name: fake_identity(name) for name in d.FILE_FIELDS},
        "members": 1, "exports": ["tinyasr_synthetic"], "link_probe": {"abi_runtime": 10},
        "probe_identity": {
            "xcode": "Xcode 27.2\nBuild version 27B52", "clang": "Apple clang version 21.0.0",
            "tools": {name: fake_identity(name) for name in ("clang", "ld", "nm")},
            "sdk_settings": fake_identity("settings"),
            "link_deps": {name: fake_identity(name) for name in
                          ("libLTO.dylib", "clang_runtime", "libSystem.tbd", "Security.tbd", "CoreFoundation.tbd")},
            "probe_headers": {name: fake_identity(name) for name in
                              ("clang_stdint", "clang_stddef", "sdk_stdint", "sdk_types")},
        },
    }
    manifest["files"]["libtinyasr.a"] = {
        "size": archive.stat().st_size, "sha256": hashlib.sha256(archive.read_bytes()).hexdigest()}
    (path / "manifest.json").write_bytes(d.canonical(manifest))
    return path, manifest


class ArchiveDiagnosticTest(unittest.TestCase):
    def test_bounded_fingerprint_report_and_differing_component(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            path, manifest = fixture(work)
            line = d.inspect(work, v.NATIVE, v.UPSTREAM)
            result = json.loads(line)
            self.assertEqual(result["kind"], "UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY")
            self.assertEqual(result["candidate_input_key"], manifest["input_key"])
            self.assertTrue(result["candidate_manifest_key_matches_recomputed"])
            self.assertEqual(result["candidate_archive_bytes_not_attested"], manifest["files"]["libtinyasr.a"])
            self.assertEqual(result["input_component_sha256"], {name:d.fingerprint(value)
                                                                 for name,value in manifest["inputs"].items()})
            self.assertLess(len(line), d.MAX_REPORT)
            for forbidden in (str(work), "libsynthetic-00.rlib", "bin/rustc",
                              "rustc 1.98.0 synthetic", "/usr/bin:/bin", "synthetic candidate",
                              "PASS", "archive_attestation"):
                self.assertNotIn(forbidden, line)
            changed = copy.deepcopy(manifest)
            changed["inputs"]["tool_identity"]["rust_target_libraries"]["libsynthetic-00.rlib"] = fake_identity("changed")
            changed["input_key"] = d.fingerprint(changed["inputs"])
            (path/"manifest.json").write_bytes(d.canonical(changed))
            newer = json.loads(d.inspect(work, v.NATIVE, v.UPSTREAM))
            self.assertNotEqual(result["candidate_input_key"], newer["candidate_input_key"])
            self.assertEqual(result["candidate_archive_bytes_not_attested"], newer["candidate_archive_bytes_not_attested"])
            self.assertEqual([k for k in d.INPUT_FIELDS if result["input_component_sha256"][k]
                              != newer["input_component_sha256"][k]], ["tool_identity"])
            self.assertEqual([k for k in d.RUST_FIELDS if result["rust_component_sha256"][k]
                              != newer["rust_component_sha256"][k]], ["rust_target_libraries"])
            self.assertNotEqual(result["rust_file_identities_by_name_sha256"]["rust_target_libraries"],
                                newer["rust_file_identities_by_name_sha256"]["rust_target_libraries"])

    def test_malformed_or_unbounded_metadata_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            path, good = fixture(work)
            def reject(change, *, rekey=True):
                bad = copy.deepcopy(good)
                change(bad)
                if rekey: bad["input_key"] = d.fingerprint(bad["inputs"])
                (path/"manifest.json").write_bytes(d.canonical(bad))
                with self.assertRaises(ValueError): d.inspect(work,v.NATIVE,v.UPSTREAM)
            reject(lambda x:x.update(extra="secret /private/path"))
            reject(lambda x:x["inputs"].update(extra="raw environment"))
            reject(lambda x:x["inputs"]["tool_identity"].update(extra="raw"))
            reject(lambda x:x["inputs"]["native_build_environment"].update(SECRET="credential"))
            reject(lambda x:x["inputs"].update(target="android-arm64-v8a"))
            reject(lambda x:x["inputs"].update(schema=True))
            reject(lambda x:x["inputs"]["rust_flags"].append("/private/path"))
            reject(lambda x:x["inputs"]["tool_identity"]["rust_target_libraries"].update({"../private":fake_identity("x")}))
            reject(lambda x:x["inputs"]["tool_identity"]["rust_target_libraries"].update(
                {f"libsynthetic-{n}.rlib":fake_identity("x") for n in range(d.MAX_LIBRARY_ENTRIES+1)}))
            reject(lambda x:x["inputs"]["builder"].update(sha256="not-sha"))
            reject(lambda x:x["files"]["libtinyasr.a"].update(size=True))
            reject(lambda x:x["probe_identity"]["tools"].update(extra=fake_identity("x")))
            reject(lambda x:x["link_probe"].update(abi_runtime=True))
            reject(lambda x:x.update(input_key="0"*64),rekey=False)
            for data in (b"{", b'{"inputs":{"hidden":1,"hidden":2}}',
                         d.canonical(good).replace(b'"schema":2',b'"schema":NaN'),
                         b" "* (d.MAX_MANIFEST+1), b"["*2000+b"0"+b"]"*2000):
                (path/"manifest.json").write_bytes(data)
                with self.assertRaises((ValueError,RecursionError)): d.inspect(work,v.NATIVE,v.UPSTREAM)

    def test_missing_and_symlink_files_and_ancestor_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp)
            with self.assertRaises(OSError): d.inspect(work,v.NATIVE,v.UPSTREAM)
            path,_=fixture(work)
            for name in ("manifest.json","libtinyasr.a"):
                src=path/name; alternate=path/(name+".real")
                src.rename(alternate);src.symlink_to(alternate)
                with self.assertRaises(ValueError):d.inspect(work,v.NATIVE,v.UPSTREAM)
                src.unlink();alternate.rename(src)
            target=work/"producer-build"
            alternate=work/"alternate-output"
            target.rename(alternate);target.symlink_to(alternate,target_is_directory=True)
            with self.assertRaises(ValueError):d.inspect(work,v.NATIVE,v.UPSTREAM)

    def test_archive_mismatch_and_nonregular_oversized_files_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp);path,_=fixture(work)
            archive=path/"libtinyasr.a"
            archive.write_bytes(b"changed bytes")
            with self.assertRaises(ValueError):d.inspect(work,v.NATIVE,v.UPSTREAM)
            with archive.open("wb") as stream:stream.truncate(d.MAX_ARCHIVE+1)
            with self.assertRaises(ValueError):d.inspect(work,v.NATIVE,v.UPSTREAM)
            archive.unlink()
            os.mkfifo(archive)
            with self.assertRaises(ValueError):d.inspect(work,v.NATIVE,v.UPSTREAM)

    def test_compile_failure_still_original_exception_no_receipt_and_safe_log(self):
        for valid in (True,False):
            with self.subTest(valid=valid), tempfile.TemporaryDirectory() as tmp:
                work=Path(tmp);path,manifest=fixture(work)
                if not valid:
                    manifest["raw-secret"]="/private/not-for-logs"
                    (path/"manifest.json").write_bytes(d.canonical(manifest))
                error=subprocess.CalledProcessError(1,["kotlin","build"])
                captured=io.StringIO()
                with patch.object(v,"preflight"), patch.object(v,"git_snapshot"), \
                     patch.object(v,"run",side_effect=[None,error]), contextlib.redirect_stdout(captured):
                    with self.assertRaises(subprocess.CalledProcessError) as failure:
                        v.compile_macos(work,{"KOTLIN_SHARED_CACHE_DIR":str(work/"cache")},work)
                self.assertIs(failure.exception,error)
                self.assertFalse((work/"compile.json").exists())
                log=captured.getvalue()
                self.assertNotIn(str(work),log)
                self.assertNotIn("/private/not-for-logs",log)
                self.assertNotIn("PASS compile",log)
                if valid:
                    self.assertIn("UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY",log)
                    self.assertIn("UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY",log)
                    self.assertIn("structure diagnostic UNAVAILABLE",log)
                    self.assertNotIn("UNTRUSTED_ARCHIVE_STRUCTURE_ONLY",log)
                else:self.assertIn("UNAVAILABLE (missing/invalid/unsafe)",log)

    def test_success_path_never_inspects_candidate(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp)
            with patch.object(v,"preflight"),patch.object(v,"git_snapshot"),patch.object(v,"run"), \
                 patch.object(v,"stage_receipt",return_value={"stage":"compile"}), \
                 patch.object(v,"summary"),patch.object(d,"inspect_failure") as inspect:
                v.compile_macos(work,{"KOTLIN_SHARED_CACHE_DIR":str(work/"cache")},work)
            inspect.assert_not_called()
            self.assertEqual(json.loads((work/"compile.json").read_text()),{"stage":"compile"})


if __name__ == "__main__":
    unittest.main()
