"""Device- and model-free staging boundary tests."""
import gzip
import hashlib
import json
from unittest.mock import patch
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
            checkout = Path(root).resolve()/"other-checkout"
            checkout.mkdir()
            (checkout/".git").write_text("gitdir: dummy")
            output = checkout/"weights"
            with self.assertRaisesRegex(ValueError, "outside Git"):
                packs.stage(Path(root).resolve()/"absent-models", output, ["latin"])
            self.assertFalse(output.exists())
            alias = Path(root).resolve()/"alias"
            alias.symlink_to(checkout, target_is_directory=True)
            with self.assertRaisesRegex(ValueError, "outside Git"):
                packs.stage(Path(root).resolve()/"absent-models", alias/"weights", ["latin"])
            self.assertFalse(output.exists())

    def test_unknown_or_duplicate_selection_refused(self):
        with tempfile.TemporaryDirectory(prefix="tinyasr-web-pack-test-", dir="/tmp") as root:
            output = Path(root).resolve()/"weights"
            for selection in ([], ["common"], ["paragraph"], ["latin","latin"], ["unknown"]):
                with self.assertRaisesRegex(ValueError, "distinct language"):
                    packs.stage(Path(root).resolve()/"absent-models", output, selection)
                self.assertFalse(output.exists())

    def test_web_common_excludes_unsupported_paragraph(self):
        self.assertEqual(packs.WEB["common"][2], ("silero_vad.onnx.gz","tinylid.bin.gz"))
        self.assertIn("dependencies = listOf(CommonPack)", packs.descriptor("latin"))
        self.assertIn("tinyasr-model-common", packs.module("latin"))
        self.assertEqual(packs.WEB["paragraph"][2], ("tinypar.tpar.gz",))
        self.assertNotIn("dependencies = listOf(CommonPack)",packs.descriptor("paragraph"))

    def test_selected_prepare_keeps_canonical_helper(self):
        with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
            root=Path(tmp).resolve()
            packs.prepare(root/"all")
            packs.prepare(root/"selected", ["latin"])
            packs.prepare(root/"optional", ["latin"], True)
            for name,expected in (("selected",{"common","latin"}),
                                  ("optional",{"common","latin","paragraph"}),
                                  ("all",set(packs.WEB))):
                self.assertEqual({p.name.removeprefix("tinyasr-model-") for p in (root/name).iterdir() if p.is_dir()},expected)
                helper=Path("tinyasr-model-common/src/WebPackSource.kt")
                self.assertEqual((root/name/helper).read_bytes(),(root/"all"/helper).read_bytes())
            self.assertEqual((root/"selected/tinyasr-model-latin/src/LatinPack.kt").read_text(),packs.descriptor("latin"))
            alias=root/"alias";alias.symlink_to(root,target_is_directory=True)
            with self.assertRaisesRegex(ValueError,"no symlinks"):
                packs.prepare(alias/"unexpected",["latin"])
            self.assertFalse((root/"unexpected").exists())

    def test_selected_only_stage_and_receipt(self):
        with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
            root=Path(tmp).resolve()
            models=root/"models";models.mkdir()
            pins={}
            def identity(b): return {"size":len(b),"sha256":hashlib.sha256(b).hexdigest()}
            for name in ("common","latin","paragraph"):
                for file in packs.WEB[name][2]:
                    raw=file.encode();encoded=gzip.compress(raw,mtime=0)
                    pins[file]=(identity(encoded),identity(raw),"ASR")
                    if name!="paragraph": (models/file).write_bytes(encoded)
            with patch("packs.pinned",side_effect=pins.__getitem__), patch.object(packs,"pinned",side_effect=pins.__getitem__):
                packs.stage(models,root/"selected",["latin"])
                receipt=json.loads((root/"selected/receipt.json").read_text())
                expected={f"tinyasr-models/{name}/{file}.pack" for name in ("common","latin") for file in packs.WEB[name][2]}
                self.assertEqual(set(receipt),expected)
                with self.assertRaises((ValueError,FileNotFoundError)):
                    packs.stage(models,root/"missing",["latin"],True)
                self.assertFalse((root/"missing").exists())
                selected_file=models/"en-es-it-pt.tzf.gz"
                original=selected_file.read_bytes();selected_file.write_bytes(b"invalid")
                with self.assertRaises(ValueError):
                    packs.stage(models,root/"bad-pin",["latin"])
                self.assertFalse((root/"bad-pin").exists())
                selected_file.write_bytes(original)
                alias=root/"alias";alias.symlink_to(models,target_is_directory=True)
                with self.assertRaisesRegex(ValueError,"no symlinks"):
                    packs.stage(alias,root/"bad-alias",["latin"])
                self.assertFalse((root/"bad-alias").exists())
                with patch.object(packs.shutil,"copyfile",side_effect=OSError("simulated write failure")):
                    with self.assertRaises(OSError):packs.stage(models,root/"partial",["latin"])
                self.assertFalse((root/"partial/receipt.json").exists())
                with self.assertRaisesRegex(ValueError,"new scratch"):
                    packs.stage(models,root/"partial",["latin"])


if __name__ == "__main__":
    unittest.main()
