"""Device- and model-free staging boundary tests."""
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("web_packs", Path(__file__).with_name("packs.py"))
packs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(packs)


class PackTests(unittest.TestCase):
    def test_checkout_refusal_before_model_read(self):
        with tempfile.TemporaryDirectory(prefix="tinyasr-web-pack-test-", dir="/tmp") as root:
            checkout = Path(root)/"other-checkout"
            checkout.mkdir()
            (checkout/".git").write_text("gitdir: dummy")
            output = checkout/"weights"
            with self.assertRaisesRegex(ValueError, "outside Git"):
                packs.stage(Path(root)/"absent-models", output, ["latin"])
            self.assertFalse(output.exists())
            alias = Path(root)/"alias"
            alias.symlink_to(checkout, target_is_directory=True)
            with self.assertRaisesRegex(ValueError, "outside Git"):
                packs.stage(Path(root)/"absent-models", alias/"weights", ["latin"])
            self.assertFalse(output.exists())

    def test_unknown_or_duplicate_selection_refused(self):
        with tempfile.TemporaryDirectory(prefix="tinyasr-web-pack-test-", dir="/tmp") as root:
            output = Path(root)/"weights"
            for selection in ([], ["common"], ["paragraph"], ["latin","latin"], ["unknown"]):
                with self.assertRaisesRegex(ValueError, "distinct language"):
                    packs.stage(Path(root)/"absent-models", output, selection)
                self.assertFalse(output.exists())

    def test_web_common_excludes_unsupported_paragraph(self):
        self.assertEqual(packs.WEB["common"][2], ("silero_vad.onnx.gz","tinylid.bin.gz"))
        self.assertIn("dependencies = listOf(CommonPack)", packs.descriptor("latin"))
        self.assertIn("tinyasr-model-common", packs.module("latin"))
        self.assertEqual(packs.WEB["paragraph"][2], ("tinypar.tpar.gz",))
        self.assertNotIn("dependencies = listOf(CommonPack)",packs.descriptor("paragraph"))


if __name__ == "__main__":
    unittest.main()
