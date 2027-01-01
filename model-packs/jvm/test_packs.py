import tempfile
import gzip
import hashlib
import json
import zipfile
from unittest.mock import patch
import unittest
from pathlib import Path

from packs import outside_checkout, prepare, selection, stage, PINS, OPTIONAL_PINS, descriptor, optional_revision, PIN, pom, VERSION, GROUP


class StagingGuardTest(unittest.TestCase):
    def test_refuses_checkout_worktree_and_symlink_before_input_access(self):
        with tempfile.TemporaryDirectory(prefix="tinyasr-pack-guard-") as tmp:
            root = Path(tmp)
            checkout = root / "checkout"
            checkout.mkdir()
            (checkout / ".git").mkdir()
            worktree = root / "worktree"
            worktree.mkdir()
            (worktree / ".git").write_text("gitdir: /not-opened\n")
            alias = root / "alias"
            alias.symlink_to(checkout, target_is_directory=True)
            for dest in (checkout / "out", worktree / "nested/out", alias / "out"):
                with self.subTest(dest=dest), self.assertRaisesRegex(ValueError, "outside Git"):
                    # Deliberately missing inputs: guard must reject first.
                    stage(root / "missing-build", root / "missing-models", dest)
                self.assertFalse(dest.exists())
            outside_checkout(root / "safe-out")
            self.assertFalse((root / "safe-out").exists())

    def test_v2_optional_paragraph_does_not_rebind_v1(self):
        self.assertIn("tinypar.tpar.gz",PINS["common"][2])
        self.assertNotIn("tinypar.tpar.gz",OPTIONAL_PINS["common"][2])
        self.assertEqual(OPTIONAL_PINS["paragraph"][2],("tinypar.tpar.gz",))
        for name in PINS:
            self.assertNotEqual(optional_revision(name),f"{PIN}-{name}")
            self.assertIn(optional_revision(name),descriptor(name))
        self.assertNotIn("dependencies = listOf(CommonPack)",descriptor("paragraph"))
        self.assertIn("tinyasr-model-common",pom("paragraph"))
        self.assertEqual(VERSION,"0.0.2-local")


class SelectivePackingTest(unittest.TestCase):
    def test_order_and_closure(self):
        self.assertEqual(selection(), tuple(OPTIONAL_PINS))
        self.assertEqual(selection(["latin"]), ("common","latin"))
        self.assertEqual(selection(["paragraph","latin","latin"]), ("common","latin","paragraph"))
        self.assertEqual(selection(["paragraph"]), ("common","paragraph"))
        self.assertEqual(selection(["common"]), ("common",))
        for requested in ([], ["unknown"], iter(()), "latin"):
            with self.assertRaises(ValueError):
                selection(requested)

    def test_prepare_selected_and_existing_symlink_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            dest=root/"prepared"
            prepare(dest,["latin","latin"])
            self.assertEqual((dest/"project.yaml").read_text(),"modules:\n  - common\n  - latin\n")
            self.assertEqual({p.name for p in dest.iterdir() if p.is_dir()},{"common","latin"})
            self.assertEqual((dest/"latin/src/LatinPack.kt").read_text(),descriptor("latin"))
            with self.assertRaisesRegex(ValueError,"new scratch"):
                prepare(dest,["latin"])
            alias=root/"alias";alias.symlink_to(root,target_is_directory=True)
            with self.assertRaisesRegex(ValueError,"no symlinks"):
                prepare(alias/"new",["latin"])
            self.assertFalse((root/"new").exists())

    @staticmethod
    def fixture(root):
        models=root/"models";models.mkdir()
        build=root/"build";build.mkdir()
        pins={}
        def identity(data):
            return {"size":len(data),"sha256":hashlib.sha256(data).hexdigest()}
        for name in selection(["latin"]):
            symbol,_,files=OPTIONAL_PINS[name]
            for file in files:
                decoded=("synthetic:"+file).encode()
                encoded=gzip.compress(decoded,mtime=0)
                (models/file).write_bytes(encoded)
                pins[file]=(identity(encoded),identity(decoded),"ASR")
            dest=build/"tasks"/f"_{name}_jarJvm";dest.mkdir(parents=True)
            expected={"META-INF/MANIFEST.MF",f"META-INF/{name}.kotlin_module",
                      f"top/aporia/tinyasr/packs/{symbol}Anchor.class", f"top/aporia/tinyasr/packs/{symbol}Kt.class"}
            if name=="common":
                expected.update({"top/aporia/tinyasr/packs/BundledModelSource.class",
                                 "top/aporia/tinyasr/packs/BundledModelSource$jar$1$1.class"})
            with zipfile.ZipFile(dest/f"{name}-jvm.jar","w") as jar:
                for entry in sorted(expected):
                    jar.writestr(entry,b"synthetic binding fixture")
        return build,models,pins

    def test_partial_write_never_commits_receipt(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            build,models,pins=self.fixture(root)
            output=root/"partial"
            with patch("packs.pinned",side_effect=pins.__getitem__):
                with patch("packs.shutil.copyfileobj",side_effect=OSError("synthetic write fault")):
                    with self.assertRaises(OSError):
                        stage(build,models,output,["latin"])
                self.assertTrue(output.is_dir())
                self.assertFalse((output/"pack-receipt.json").exists())
                with self.assertRaisesRegex(ValueError,"new scratch"):
                    stage(build,models,output,["latin"])

    def test_selected_only_stage_and_invalid_inputs_no_receipt(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            build,models,pins=self.fixture(root)
            output=root/"repo"
            with patch("packs.pinned",side_effect=pins.__getitem__):
                stage(build,models,output,["latin"])
                receipt=json.loads((output/"pack-receipt.json").read_text())
                self.assertEqual(set(receipt),{"common","latin"})
                for name in selection(["latin"]):
                    jar=output/GROUP.replace(".","/")/f"tinyasr-model-{name}"/VERSION/f"tinyasr-model-{name}-{VERSION}.jar"
                    with zipfile.ZipFile(jar) as archive:
                        self.assertEqual({n for n in archive.namelist() if n.startswith("tinyasr-models/")},
                                         {f"tinyasr-models/{name}/{file}" for file in OPTIONAL_PINS[name][2]})
                selected=models/"en-es-it-pt.tzf.gz"
                original=selected.read_bytes();selected.write_bytes(b"invalid")
                with self.assertRaises(ValueError):stage(build,models,root/"bad-model",["latin"])
                self.assertFalse((root/"bad-model").exists())
                selected.write_bytes(original)
                raw=build/"tasks/_latin_jarJvm/latin-jvm.jar"
                with zipfile.ZipFile(raw,"a") as jar:jar.writestr("unexpected.class",b"bad")
                with self.assertRaisesRegex(ValueError,"unexpected binding"):
                    stage(build,models,root/"bad-binding",["latin"])
                self.assertFalse((root/"bad-binding").exists())
                alias=root/"model-alias";alias.symlink_to(models,target_is_directory=True)
                with self.assertRaisesRegex(ValueError,"no symlinks"):
                    stage(build,alias,root/"bad-alias",["latin"])
                self.assertFalse((root/"bad-alias").exists())


if __name__ == "__main__":
    unittest.main()
