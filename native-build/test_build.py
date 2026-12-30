"""Fast negative tests for artifact parsing and exclusive install (no compiler)."""
import importlib.util
import json
import struct
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("native_builder", Path(__file__).with_name("build.py"))
b = importlib.util.module_from_spec(spec)
spec.loader.exec_module(b)


def ar_member(name, data):
    header = f"{name:<16}{0:<12}{0:<6}{0:<6}{644:<8}{len(data):<10}`\n".encode()
    assert len(header) == 60
    return header + data + (b"\n" if len(data) % 2 else b"")


def elf(machine):
    data = bytearray(64)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<HH", data, 16, 1, machine)
    return bytes(data)


def mach(machine=0x0100000C):
    data = bytearray(32)
    data[:4] = b"\xcf\xfa\xed\xfe"
    struct.pack_into("<I", data, 4, machine)
    struct.pack_into("<I", data, 12, 1)
    return bytes(data)


class BuildValidationTest(unittest.TestCase):
    def test_each_member_checked_not_just_first(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"lib.a"
            p.write_bytes(b"!<arch>\n" + ar_member("one.o/", elf(183)) + ar_member("two.o/", elf(183)))
            self.assertEqual(b.archive_arch(p, "android-arm64-v8a"), 2)
            p.write_bytes(b"!<arch>\n" + ar_member("one.o/", elf(183)) + ar_member("two.o/", elf(62)))
            with self.assertRaisesRegex(ValueError, "wrong ELF"):
                b.archive_arch(p, "android-arm64-v8a")
            p.write_bytes(b"!<arch>\n" + ar_member("one.o/", mach()))
            self.assertEqual(b.archive_arch(p, "macos-arm64"), 1)
            with self.assertRaisesRegex(ValueError, "wrong ELF"):
                b.archive_arch(p, "android-arm64-v8a")

    def test_reject_thin_truncated_and_empty_archive(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"lib.a"
            for value in (b"!<thin>\n", b"!<arch>\n", b"!<arch>\n"+ar_member("member.o/", mach())[:-1]):
                p.write_bytes(value)
                with self.assertRaises(ValueError):
                    b.archive_arch(p, "macos-arm64")

    def test_bsd_extended_name(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"lib.a"
            name = b"long-name-object.o\x00"
            p.write_bytes(b"!<arch>\n"+ar_member(f"#1/{len(name)}", name+mach()))
            self.assertEqual(b.archive_arch(p, "macos-arm64"), 1)

    def test_duplicate_json_keys_rejected_nested(self):
        with self.assertRaisesRegex(ValueError, "duplicate JSON key"):
            json.loads('{"inputs":{"target":"one","target":"two"}}', object_pairs_hook=b.unique_object)

    def test_symlink_and_nonmatching_source_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d); (p/"file").write_text("a"); (p/"link").symlink_to(p/"file")
            with self.assertRaisesRegex(ValueError, "symlink forbidden"):
                b.exact_files(p)

    def test_exclusive_install_preserves_existing_destination(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d); source = p/"source"; dest = p/"dest"
            source.mkdir(); dest.mkdir(); (dest/"existing").write_text("keep")
            with self.assertRaises(OSError):
                b.rename_exclusive(source, dest)
            self.assertEqual((dest/"existing").read_text(), "keep")
            self.assertTrue(source.exists())
            other = p/"new"
            b.rename_exclusive(source, other)
            self.assertTrue(other.exists())
            self.assertFalse(source.exists())

    def test_attestation_exact_schema_and_key(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"attestations.json"
            inputs = {"target": "macos-arm64", "build": 1}
            archive = {"size": 123, "sha256": "a"*64}
            records = {b.key(inputs): {"target": "macos-arm64", "archive": archive}}
            p.write_bytes(b.encoded({"schema": 1, "archives": records}))
            parsed = b.archive_attestations(p)
            self.assertEqual(b.expected_archive(inputs, parsed), archive)
            self.assertIsNone(b.expected_archive({"target": "macos-arm64", "build": 2}, parsed))
            records[b.key(inputs)]["archive"]["size"] = True
            p.write_bytes(b.encoded({"schema": 1, "archives": records}))
            with self.assertRaisesRegex(ValueError, "invalid attested archive identity"):
                b.archive_attestations(p)

    def test_ambient_ancestor_cargo_config_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d); source = root/"nested/source"; source.mkdir(parents=True)
            cargo = root/".cargo"; cargo.mkdir()
            (cargo/"config.toml").write_text("# not read by validator")
            with self.assertRaisesRegex(ValueError, "ambient Cargo config forbidden"):
                b.reject_ambient_cargo_config(source)

    def test_trusted_identity_rejects_even_self_consistent_fake_manifest(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"lib.a"; p.write_bytes(b"genuine")
            trusted = b.identity(p)
            p.write_bytes(b"counterfeit")
            self.assertNotEqual(b.identity(p), trusted)
            with self.assertRaisesRegex(ValueError, "archive digest differs from trusted"):
                b.require_archive_identity(p, trusted)

    def test_input_key_canonical_and_sensitive(self):
        self.assertEqual(b.key({"a": 1,"b": 2}), b.key({"b": 2,"a": 1}))
        for field in ("target", "abi", "source", "toolchain", "flags"):
            self.assertNotEqual(b.key({field: "old"}), b.key({field: "new"}))


if __name__ == "__main__":
    unittest.main()
