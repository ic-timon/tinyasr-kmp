"""Model-free Apple selective staging boundary tests; no compiler/device."""
import gzip
import hashlib
import importlib.util
import json
import shutil
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("apple_packs", Path(__file__).with_name("packs.py"))
packs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(packs)


def identity(data):
    return {"size":len(data),"sha256":hashlib.sha256(data).hexdigest()}


class PackTests(unittest.TestCase):
    def test_layout_selection_compatibility(self):
        self.assertTrue(callable(packs.outside_checkout))  # historical simulator/UIKit proof entrypoints
        self.assertEqual(packs.build_selection("v1"), tuple(packs.PINS))
        self.assertEqual(packs.build_selection("v2"), tuple(packs.OPTIONAL_PINS))
        self.assertEqual(packs.build_selection("v2", ["latin","latin","paragraph"]), ("common","latin","paragraph"))
        self.assertEqual(packs.link_selection("v1",None,False),("common","latin","mandarin"))
        self.assertEqual(packs.link_selection("v2",None,True),("common","latin","mandarin","paragraph"))
        self.assertEqual(packs.link_selection("v2",["latin"],False),("common","latin"))
        with self.assertRaises(ValueError):packs.build_selection("v1",["latin"])
        with self.assertRaises(ValueError):packs.link_selection("v1",["latin"],False)
        with self.assertRaises(ValueError):packs.link_selection("v1",None,True)
        for invalid in ([], ["unknown"], "latin"):
            with self.assertRaises(ValueError):packs.build_selection("v2",invalid)

    @staticmethod
    def fixture(root):
        models=root/"models";models.mkdir()
        cache=root/"cache";cache.mkdir()
        core=root/"core";core.mkdir()
        pins={}
        for name in ("common","latin","paragraph","mandarin","cantonese"):
            for file in packs.OPTIONAL_PINS[name][2]:
                decoded=("synthetic:"+file).encode()
                encoded=gzip.compress(decoded,mtime=0)
                pins[file]=(identity(encoded),identity(decoded),"ASR")
                if name in ("common","latin"):
                    (models/file).write_bytes(encoded)
        return models,cache,core,pins

    @staticmethod
    def fake_dependencies(_build,_cache,target,dest):
        _,suffix,_,_=packs.TARGETS[target]
        names=["tinyasr-kmp.klib","tinyasr-kmp-cinterop-tinyasr.klib"]
        for artifact,version in packs.DEPS:
            stem=artifact+"-"+suffix+"-"+version
            names.append(stem+".klib")
            if artifact=="atomicfu":names.append(stem+"-cinterop-interop.klib")
        paths=[]
        for filename in names:
            path=dest/filename;path.write_bytes(filename.encode());paths.append(path)
        return paths

    @staticmethod
    def fake_compile(args,check):
        output=Path(args[args.index("-o")+1]).with_suffix(".klib")
        native=args[args.index("-target")+1]
        name=args[args.index("-module-name")+1]
        common="tinyasr-model-common"+("-v2" if name.endswith("-v2") else "")
        manifest=(f"native_targets={native}\ncompiler_version=2.5.0\nbuiltins_platform=NATIVE\n"
                  f"unique_name={name}\ndepends={common}\n")
        with zipfile.ZipFile(output,"w") as archive:archive.writestr("default/manifest",manifest)

    def test_selected_stage_receipt_and_link_preflight(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            models,cache,core,pins=self.fixture(root)
            stage=root/"staged"
            args=SimpleNamespace(layout="v2",pack=["latin"],target=["macosArm64"],output=stage,
                                 models=models,cache=cache,core_build=core,konanc=root/"never-run")
            with patch("packs.pinned",side_effect=pins.__getitem__), patch.object(packs,"pinned",side_effect=pins.__getitem__), \
                 patch.object(packs,"copy_dependencies",side_effect=self.fake_dependencies), \
                 patch.object(packs.subprocess,"run",side_effect=self.fake_compile):
                packs.build(args)
                receipt=packs.load_receipt(stage,"v2")
                self.assertEqual(set(receipt["resources"]),{"common","latin"})
                self.assertEqual(set(receipt["targets"]["macosArm64"]["packs"]),{"common","latin"})
                self.assertEqual({p.name for p in (stage/"resources").iterdir()},{"common","latin"})
                holder=(stage/"bindings/AppleModelPacks.kt").read_text()
                self.assertIn('setOf("common", "latin", "mandarin", "cantonese", "paragraph")',holder)
                names=("common","latin")
                packs.validate_link(stage,"macosArm64",names,receipt,"v2")
                app=root/"app";app.mkdir()
                bundles=packs.selected_resources(stage,names,app,True,"v2")
                self.assertEqual({p.name for p in bundles},{"common.bundle","latin.bundle"})
                for layout,selection in (("v1",names),("v2",("common","latin","mandarin"))):
                    out=root/("bad-"+layout);out.mkdir()
                    with self.assertRaises(ValueError):
                        packs.selected_resources(stage,selection,out,True,layout)
                    self.assertFalse((out/"TinyASRModels").exists())
                # Receipt alteration is rejected before creating an app or copying weights.
                altered=json.loads((stage/"pack-receipt.json").read_text())
                altered["resources"]["latin"]["en-es-it-pt.tzf.gz"]["sha256"]="0"*64
                (stage/"pack-receipt.json").write_text(json.dumps(altered))
                out=root/"bad-receipt";out.mkdir()
                with self.assertRaisesRegex(ValueError,"receipt differs"):
                    packs.selected_resources(stage,names,out,True,"v2")
                self.assertFalse((out/"TinyASRModels").exists())
                (stage/"pack-receipt.json").write_text(json.dumps(receipt))
                link_args=SimpleNamespace(layout="v2",pack=None,paragraph=False,target=["macosArm64"],
                                          output=root/"bad-link",stage=stage,konanc=root/"never-run")
                with self.assertRaisesRegex(ValueError,"missing from receipt"):
                    packs.link(link_args)
                self.assertFalse(link_args.output.exists())
                # Selected binding hash wrong (not a missing resource) also rejected before output.
                altered=json.loads(json.dumps(receipt))
                altered["targets"]["macosArm64"]["packs"]["latin"]["sha256"]="0"*64
                (stage/"pack-receipt.json").write_text(json.dumps(altered))
                link_args.pack=["latin"]
                with self.assertRaisesRegex(ValueError,"pack receipt differs"):
                    packs.link(link_args)
                self.assertFalse(link_args.output.exists())

    def test_historical_default_receipt_shapes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            models,cache,core,pins=self.fixture(root)
            # Complete only this synthetic model inventory for historical defaults.
            for file in pins:
                (models/file).write_bytes(gzip.compress(("synthetic:"+file).encode(),mtime=0))
            with patch("packs.pinned",side_effect=pins.__getitem__), patch.object(packs,"pinned",side_effect=pins.__getitem__), \
                 patch.object(packs,"copy_dependencies",side_effect=self.fake_dependencies), \
                 patch.object(packs.subprocess,"run",side_effect=self.fake_compile):
                for layout in ("v1","v2"):
                    output=root/layout
                    args=SimpleNamespace(layout=layout,pack=None,target=["macosArm64"],output=output,
                                         models=models,cache=cache,core_build=core,konanc=root/"never-run")
                    packs.build(args)
                    r=packs.load_receipt(output,layout)
                    self.assertEqual(set(r),{"resources","targets"} | ({"layout"} if layout=="v2" else set()))
                    self.assertEqual(set(r["resources"]),set(packs.inventory(layout)))
                    self.assertEqual(set(r["targets"]["macosArm64"]["packs"]),set(packs.inventory(layout)))
                    source=Path(packs.__file__).with_name("AppleModelPacks.kt").read_text()
                    if layout=="v2":
                        source=source.replace('setOf("common", "latin", "mandarin", "cantonese")',
                                              'setOf("common", "latin", "mandarin", "cantonese", "paragraph")')
                    self.assertEqual((output/"bindings/AppleModelPacks.kt").read_text(),source)
                    host=root/("host-"+layout);host.mkdir()
                    bundles=packs.selected_resources(output,("common","latin"),host,False,layout)
                    self.assertEqual({p.name for p in bundles},{"common.bundle","latin.bundle"})
                    self.assertEqual((host/"TinyASRModels/common.bundle/tinypar.tpar.gz").exists(),layout=="v1")

    def test_bad_inputs_and_partial_receipt(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            models,cache,core,pins=self.fixture(root)
            args=SimpleNamespace(layout="v2",pack=["latin","paragraph"],target=["macosArm64"],
                                 output=root/"bad",models=models,cache=cache,core_build=core,konanc=root/"never-run")
            with patch("packs.pinned",side_effect=pins.__getitem__), patch.object(packs,"pinned",side_effect=pins.__getitem__):
                with self.assertRaises((ValueError,FileNotFoundError)):packs.build(args)
                self.assertFalse(args.output.exists())
                args.pack=["latin"]
                alias=root/"alias";alias.symlink_to(models,target_is_directory=True)
                args.models=alias
                with self.assertRaisesRegex(ValueError,"no symlinks"):packs.build(args)
                self.assertFalse(args.output.exists())
                args.models=models
                checkout=root/"checkout";checkout.mkdir();(checkout/".git").write_text("gitdir: dummy")
                args.output=checkout/"bad"
                with self.assertRaisesRegex(ValueError,"outside Git"):packs.build(args)
                self.assertFalse(args.output.exists())
                args.output=root/"partial"
                with patch.object(packs.shutil,"copyfile",side_effect=OSError("synthetic copy failure")):
                    with self.assertRaises(OSError):packs.build(args)
                self.assertTrue(args.output.is_dir())
                self.assertFalse((args.output/"pack-receipt.json").exists())
                with self.assertRaisesRegex(ValueError,"new scratch"):packs.build(args)


if __name__=="__main__":
    unittest.main()
