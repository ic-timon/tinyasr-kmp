import io
import json
import struct
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path
from package_adapters import read_zip, relocate, sha, merge, extract_web, NESTED
from patch_aar import zip_bytes, ABIS


def elf(machine):
    data = bytearray(120)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<HH", data, 16, 3, machine)
    struct.pack_into("<Q", data, 32, 64)
    struct.pack_into("<HH", data, 54, 56, 1)
    struct.pack_into("<I", data, 64, 1)
    struct.pack_into("<Q", data, 112, 16384)
    return bytes(data)


class AdapterTests(unittest.TestCase):
    def fixture(self):
        native = {f"jni/{abi}/libg0stub.so": elf(machine) for abi, machine in ABIS.items()}
        jar = {"spike/Stub.class": b"class", **native}
        aar = {"AndroidManifest.xml": b"manifest", NESTED: zip_bytes(jar)}
        return aar, jar, {name: sha(data) for name, data in native.items()}

    def test_relocation_and_repeat(self):
        aar, _, expected = self.fixture()
        first, report = relocate(zip_bytes(aar), set(aar), expected)
        self.assertEqual(first, relocate(zip_bytes(aar), set(aar), expected)[0])
        packed = read_zip(io.BytesIO(first))
        self.assertEqual(set(report), set(expected))
        self.assertEqual({k: sha(packed[k]) for k in expected}, expected)
        self.assertEqual(set(read_zip(io.BytesIO(packed[NESTED]))), {"spike/Stub.class"})

    def test_reject_extra_missing_wrong_payloads(self):
        aar, jar, expected = self.fixture()
        for name, data in [
            ("jni/other/libg0stub.so", b"extra"),
            ("jni/arm64-v8a/libg0stub.so", elf(62)),
            ("spike/extra.so", b"extra"),
            ("META-INF/SIG-FIXTURE", b"signed"),
        ]:
            bad = dict(aar)
            bad[NESTED] = zip_bytes({**jar, name: data})
            with self.assertRaises(ValueError):
                relocate(zip_bytes(bad), set(aar), expected)
        with self.assertRaises(ValueError):
            relocate(zip_bytes({**aar, "extra.txt": b"extra"}), set(aar), expected)
        del jar["jni/arm64-v8a/libg0stub.so"]
        aar[NESTED] = zip_bytes(jar)
        with self.assertRaises(ValueError):
            relocate(zip_bytes(aar), set(aar), expected)

    def test_reject_machine_and_alignment_even_if_digest_matches(self):
        for data in [elf(62), elf(183)[:-8] + struct.pack("<Q", 4096)]:
            aar, jar, expected = self.fixture()
            path = "jni/arm64-v8a/libg0stub.so"
            jar[path] = data
            expected[path] = sha(data)
            aar[NESTED] = zip_bytes(jar)
            with self.assertRaises(ValueError):
                relocate(zip_bytes(aar), set(aar), expected)

    def test_reject_unsafe_and_duplicate_zip_entries(self):
        for names in [("../x",), ("/x",), ("x\\y",), ("x//y",),
                      ("C:/x",), ("x", "x"), ("x", "X"), ("x", "x/y"),
                      ("META-INF/FIXTURE.RSA",)]:
            stream = io.BytesIO()
            with warnings.catch_warnings():
                warnings.simplefilter("ignore")
                with zipfile.ZipFile(stream, "w") as z:
                    for name in names:
                        z.writestr(name, b"payload")
            with self.assertRaises(ValueError):
                read_zip(io.BytesIO(stream.getvalue()))

    def test_invalid_version_and_missing_roles(self):
        with tempfile.TemporaryDirectory() as scratch:
            p = Path(scratch)
            with self.assertRaises(ValueError):
                extract_web(p, "0.0.2", "0.0.1", p / "web")
            with self.assertRaises(ValueError):
                merge([], p / "out")
            self.assertFalse((p / "out").exists())
            (p / "slice.json").write_text(json.dumps({"version": "0.0.2", "role": "common"}))
            with self.assertRaises(ValueError):
                merge([p], p / "out")


if __name__ == "__main__":
    unittest.main()
