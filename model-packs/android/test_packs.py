"""Model-free selected Android pack staging tests (never invokes SDK/device)."""
import gzip
import hashlib
import importlib.util
import io
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("android_packs", Path(__file__).with_name("packs.py"))
packs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(packs)


class SelectedPackTests(unittest.TestCase):
    def test_prepare_selection_and_stable_context_helper(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            packs.prepare(root/"all")
            packs.prepare(root/"chosen", ["latin","paragraph","latin"])
            self.assertEqual({p.name for p in (root/"all").iterdir() if p.is_dir()}, set(packs.OPTIONAL_PINS))
            self.assertEqual({p.name for p in (root/"chosen").iterdir() if p.is_dir()}, {"common","latin","paragraph"})
            for name in ("common","latin","paragraph"):
                self.assertEqual(
                    {p.relative_to(root/"all"/name):p.read_bytes() for p in (root/"all"/name).rglob("*") if p.is_file()},
                    {p.relative_to(root/"chosen"/name):p.read_bytes() for p in (root/"chosen"/name).rglob("*") if p.is_file()})
            for invalid in ([], ["unknown"], "latin"):
                with self.assertRaises(ValueError):
                    packs.prepare(root/"invalid", invalid)
                self.assertFalse((root/"invalid").exists())
            alias=root/"alias";alias.symlink_to(root, target_is_directory=True)
            with self.assertRaisesRegex(ValueError,"no symlinks"):
                packs.prepare(alias/"invalid", ["latin"])
            checkout=root/"checkout";checkout.mkdir();(checkout/".git").write_text("gitdir: dummy")
            with self.assertRaisesRegex(ValueError,"outside Git"):
                packs.prepare(checkout/"invalid", ["latin"])
            self.assertFalse((checkout/"invalid").exists())

    @staticmethod
    def fixture(root):
        models=root/"models";models.mkdir()
        build=root/"build";build.mkdir()
        pins={}
        def identity(data):return {"size":len(data),"sha256":hashlib.sha256(data).hexdigest()}
        for name in ("common","latin"):
            symbol,_,files=packs.OPTIONAL_PINS[name]
            for file in files:
                decoded=("synthetic:"+file).encode()
                encoded=gzip.compress(decoded,mtime=0)
                (models/file).write_bytes(encoded)
                pins[file]=(identity(encoded),identity(decoded),"ASR")
            classes=io.BytesIO()
            expected={"META-INF/MANIFEST.MF", f"META-INF/{name}.kotlin_module",
                      f"top/aporia/tinyasr/packs/{symbol}Kt.class"}
            if name=="common":
                expected.update({"top/aporia/tinyasr/packs/AndroidModelPacks.class",
                                 "top/aporia/tinyasr/packs/AndroidModelPacks$source$1$1.class"})
            with zipfile.ZipFile(classes,"w") as jar:
                for entry in sorted(expected):
                    jar.writestr(entry,b"synthetic code fixture")
            target=build/"tasks"/f"_{name}_aarAndroidDebug";target.mkdir(parents=True)
            with zipfile.ZipFile(target/f"{name}-jvm.aar","w") as aar:
                aar.writestr("AndroidManifest.xml",
                             f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="top.aporia.tinyasr.packs.{name}">'
                             '<uses-sdk android:minSdkVersion="23" android:targetSdkVersion="36"/></manifest>')
                aar.writestr(f"libs/{name}-jvm.jar",classes.getvalue())
        absent=b"synthetic paragraph"
        pins["tinypar.tpar.gz"]=(identity(gzip.compress(absent,mtime=0)),identity(absent),"PARAGRAPH")
        return build,models,pins

    def test_selected_only_validated_before_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            build,models,pins=self.fixture(root)
            with patch("packs.pinned",side_effect=pins.__getitem__), patch.object(packs,"pinned",side_effect=pins.__getitem__):
                packs.stage(build,models,root/"selected",["latin"])
                receipt=json.loads((root/"selected/pack-receipt.json").read_text())
                self.assertEqual(set(receipt),{"common","latin"})
                for name in receipt:
                    aar=root/"selected"/packs.GROUP.replace(".","/")/packs.module_name(name)/packs.VERSION/f"{packs.module_name(name)}-{packs.VERSION}.aar"
                    with zipfile.ZipFile(aar) as archive:
                        self.assertEqual({n for n in archive.namelist() if n.startswith("assets/tinyasr-models/")},
                                         {f"assets/tinyasr-models/{name}/{file}.pack" for file in packs.OPTIONAL_PINS[name][2]})
                with self.assertRaises((ValueError,FileNotFoundError)):
                    packs.stage(build,models,root/"missing-paragraph",["latin","paragraph"])
                self.assertFalse((root/"missing-paragraph").exists())
                file=models/"en-es-it-pt.tzf.gz";original=file.read_bytes();file.write_bytes(b"wrong")
                with self.assertRaises(ValueError):packs.stage(build,models,root/"bad-pin",["latin"])
                self.assertFalse((root/"bad-pin").exists())
                file.write_bytes(original)
                alias=root/"alias";alias.symlink_to(models,target_is_directory=True)
                with self.assertRaisesRegex(ValueError,"no symlinks"):
                    packs.stage(build,alias,root/"bad-alias",["latin"])
                self.assertFalse((root/"bad-alias").exists())
                raw=build/"tasks/_latin_aarAndroidDebug/latin-jvm.aar"
                with zipfile.ZipFile(raw,"a") as aar:aar.writestr("unexpected",b"bad")
                with self.assertRaisesRegex(ValueError,"unexpected binding"):packs.stage(build,models,root/"bad-binding",["latin"])
                self.assertFalse((root/"bad-binding").exists())

    def test_partial_copy_no_completed_receipt(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            build,models,pins=self.fixture(root)
            output=root/"partial"
            with patch("packs.pinned",side_effect=pins.__getitem__), patch.object(packs,"pinned",side_effect=pins.__getitem__):
                with patch.object(packs.shutil,"copyfileobj",side_effect=OSError("synthetic write fault")):
                    with self.assertRaises(OSError):packs.stage(build,models,output,["latin"])
                self.assertTrue(output.is_dir())
                self.assertFalse((output/"pack-receipt.json").exists())
                with self.assertRaisesRegex(ValueError,"new scratch"):
                    packs.stage(build,models,output,["latin"])


if __name__ == "__main__":
    unittest.main()
