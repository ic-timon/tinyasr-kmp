import importlib.util
import tempfile
import subprocess
import sys
import os
import shutil
import unicodedata
import unittest
from unittest.mock import patch
from pathlib import Path

spec = importlib.util.spec_from_file_location("test_project", Path(__file__).with_name("test-project.py"))
entry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(entry)


class IsolatedTestEnvironment(unittest.TestCase):
    def setUp(self):
        # Never inspect the real login user's default cache during tests.
        account = tempfile.TemporaryDirectory()
        self.addCleanup(account.cleanup)
        self.account = Path(account.name)
        mock = patch.object(entry, "login_home", return_value=self.account)
        mock.start()
        self.addCleanup(mock.stop)

    def test_overrides_shared_browser_cache(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            external = {"PLAYWRIGHT_BROWSERS_PATH": "/shared/browser", "PLAYWRIGHT_SKIP_BROWSER_GC": "0"}
            env = entry.test_environment(root, external)
            self.assertEqual(env["PLAYWRIGHT_BROWSERS_PATH"], str(root.resolve() / ".test-cache/playwright"))
            self.assertEqual(env["PLAYWRIGHT_SKIP_BROWSER_GC"], "1")
            self.assertEqual(env[entry.BOOTSTRAP], str(root.resolve() / ".test-cache/kotlin-bootstrap"))
            self.assertTrue(Path(env[entry.BOOTSTRAP]).is_dir())
            self.assertEqual(external["PLAYWRIGHT_BROWSERS_PATH"], "/shared/browser")

    def test_child_receives_isolated_environment(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            supplied = dict(os.environ)
            supplied.pop(entry.BOOTSTRAP, None)
            supplied.pop("LOCALAPPDATA", None)
            supplied["HOME"] = str(self.account)
            env = entry.test_environment(root, supplied)
            result = subprocess.check_output(
                [sys.executable, "-c", "import os; print(os.environ['PLAYWRIGHT_BROWSERS_PATH']); print(os.environ['PLAYWRIGHT_SKIP_BROWSER_GC']); print(os.environ['KOTLIN_CLI_BOOTSTRAP_CACHE_DIR'])"],
                env=env, text=True,
            ).splitlines()
            self.assertEqual(result, [str(root.resolve() / ".test-cache/playwright"), "1",
                                      str(root.resolve() / ".test-cache/kotlin-bootstrap")])

    def test_rejects_cache_symlink(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            other = root / "other"
            other.mkdir()
            (root / ".test-cache").symlink_to(other, target_is_directory=True)
            with self.assertRaises(ValueError):
                entry.test_environment(root, {})
            self.assertEqual(list(other.iterdir()), [])

    def test_help_actual_script_never_writes_or_calls_vendor(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            scripts = root / "scripts"; scripts.mkdir()
            script = scripts / "test-project.py"
            shutil.copy2(Path(entry.__file__), script)
            # Both launchers are traps: calling either would be a failure.
            # No real vendor wrapper, no external cache, no network.
            for name in ("kotlin", "kotlin.bat"):
                (root/name).write_text("#!/bin/sh\ntouch vendor-ran\nexit 99\n")
                (root/name).chmod(0o700)
            home = root/"home";home.mkdir()
            before = sorted(p.relative_to(root) for p in root.rglob("*"))
            env = dict(os.environ, HOME=str(home), LOCALAPPDATA=str(home),
                       PYTHONDONTWRITEBYTECODE="1",
                       KOTLIN_CLI_BOOTSTRAP_CACHE_DIR=str(root/"never-created"))
            for args in (["--help"],["-h"],["-p","jvm","--help"],["--","--help"]):
                result = subprocess.run([sys.executable,str(script),*args],cwd=root,env=env,
                                        capture_output=True,text=True,timeout=10)
                self.assertEqual(result.returncode,0,result.stderr)
                self.assertIn("without creating caches or running Toolchain",result.stdout)
                self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))

    def test_explicit_isolated_bootstrap_preserved_no_creation(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp); project=root/"project"; project.mkdir()
            cache=root/"prior";cache.mkdir();(cache/"sentinel").write_text("prior")
            env={entry.BOOTSTRAP:str(cache),"HOME":str(root/"home")}
            result=entry.test_environment(project,env)
            self.assertEqual(result[entry.BOOTSTRAP],str(cache))
            self.assertEqual(list(cache.iterdir()),[cache/"sentinel"])
            self.assertEqual((cache/"sentinel").read_text(),"prior")
            missing=root/"not-created"
            result=entry.test_environment(project,{**env,entry.BOOTSTRAP:str(missing)})
            self.assertEqual(result[entry.BOOTSTRAP],str(missing))
            self.assertFalse(missing.exists())
            # Empty is equivalent to absent, never the vendor's default.
            result=entry.test_environment(project,{**env,entry.BOOTSTRAP:""})
            self.assertEqual(result[entry.BOOTSTRAP],str(project.resolve()/".test-cache/kotlin-bootstrap"))

    def test_explicit_bootstrap_never_vendor_default_or_parent_child(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);project=root/"project";project.mkdir()
            home=root/"home";home.mkdir()
            env={"HOME":str(home),"LOCALAPPDATA":str(home/"local")}
            for cache in (home/".cache/JetBrains/Kotlin/cli", home/"Library/Caches/JetBrains/Kotlin/cli",
                          home/"local/JetBrains/Kotlin/cli", home/".cache/JetBrains/Kotlin/cli/sub",
                          home/"Library/Caches/JetBrains/Kotlin"):
                with self.subTest(cache=cache),self.assertRaisesRegex(ValueError,"user default"):
                    entry.test_environment(project,{**env,entry.BOOTSTRAP:str(cache)})
            self.assertEqual(list(home.iterdir()),[])
            self.assertFalse((project/".test-cache").exists())

    def test_explicit_and_local_bootstrap_symlink_paths_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp); project=root/"project";project.mkdir()
            target=root/"target";target.mkdir()
            link=root/"link";link.symlink_to(target,target_is_directory=True)
            dangling=root/"dangling";dangling.symlink_to(root/"nonexistent",target_is_directory=True)
            for path in (link,link/"nested",dangling,Path("relative"),root/"target/../other"):
                with self.subTest(path=path),self.assertRaises(ValueError):
                    entry.test_environment(project,{entry.BOOTSTRAP:str(path)})
            self.assertFalse((project/".test-cache").exists())
            self.assertEqual(list(target.iterdir()),[])
            local=project/".test-cache";local.mkdir()
            (local/"kotlin-bootstrap").symlink_to(target,target_is_directory=True)
            with self.assertRaises(ValueError):entry.test_environment(project,{})
            self.assertEqual(list(target.iterdir()),[])
            self.assertEqual(list(local.iterdir()),[local/"kotlin-bootstrap"])

    def test_resolved_vendor_default_leaf_and_ancestor_aliases(self):
        for alias_kind in ("leaf", "ancestor", "dangling"):
            with self.subTest(alias=alias_kind), tempfile.TemporaryDirectory() as temp:
                root=Path(temp);home=root/"home";home.mkdir();project=root/"project";project.mkdir()
                outside=root/"elsewhere";outside.mkdir()
                marker=outside/"sentinel";marker.write_text("preserve")
                lexical=home/"Library/Caches/JetBrains/Kotlin/cli"
                if alias_kind=="ancestor":
                    link=home/"Library/Caches/JetBrains";link.parent.mkdir(parents=True)
                    physical=outside/"Kotlin/cli";physical.mkdir(parents=True)
                    link.symlink_to(outside,target_is_directory=True)
                else:
                    lexical.parent.mkdir(parents=True)
                    physical=outside/"actual"
                    if alias_kind=="leaf":physical.mkdir()
                    lexical.symlink_to(physical,target_is_directory=True)
                before=sorted(p.relative_to(root) for p in root.rglob("*"))
                for explicit in (physical,physical/"child",physical.parent):
                    with self.subTest(explicit=explicit),self.assertRaisesRegex(ValueError,"user default"):
                        entry.test_environment(project,{"HOME":str(home),entry.BOOTSTRAP:str(explicit)})
                    self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))
                    self.assertEqual(marker.read_text(),"preserve")
                # An unrelated explicitly selected cache still works.
                allowed=root/"other-isolated-cache"
                result=entry.test_environment(project,{"HOME":str(home),entry.BOOTSTRAP:str(allowed)})
                self.assertEqual(result[entry.BOOTSTRAP],str(allowed))
                self.assertFalse(allowed.exists())

    def test_implicit_and_empty_bootstrap_reject_default_alias_target_parent_child(self):
        for position in ("same","parent","child"):
            with self.subTest(position=position),tempfile.TemporaryDirectory() as temp:
                root=Path(temp);project=root/"project";project.mkdir()
                home=root/"home";home.mkdir()
                selected=project/".test-cache/kotlin-bootstrap"
                default=home/"Library/Caches/JetBrains/Kotlin/cli"
                default.parent.mkdir(parents=True)
                target={"same":selected,"parent":selected.parent,"child":selected/"child"}[position]
                default.symlink_to(target,target_is_directory=True)
                self.assertFalse(target.exists())
                before=sorted(p.relative_to(root) for p in root.rglob("*"))
                for env in ({"HOME":str(home)},{"HOME":str(home),entry.BOOTSTRAP:""}):
                    with self.assertRaisesRegex(ValueError,"user default"):
                        entry.test_environment(project,env)
                    self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))
                    self.assertFalse(target.exists())
                    self.assertFalse((project/".test-cache").exists())

    def test_account_home_defaults_excluded_with_effective_home_override(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);effective=root/"isolated-home";effective.mkdir()
            project=root/"project";project.mkdir()
            actual=self.account/"Library/Caches/JetBrains/Kotlin/cli"
            actual.mkdir(parents=True)
            actual.joinpath("sentinel").write_text("preserve")
            for path in (actual,actual/"child",actual.parent):
                with self.subTest(path=path),self.assertRaisesRegex(ValueError,"user default"):
                    entry.test_environment(project,{"HOME":str(effective),entry.BOOTSTRAP:str(path)})
            self.assertFalse((project/".test-cache").exists())
            self.assertEqual(list(actual.iterdir()),[actual/"sentinel"])

    def test_mac_unicode_and_case_aliases_rejected_before_writes(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);project=root/"project";project.mkdir()
            nfc=root/unicodedata.normalize("NFC","home\u0301")
            nfd=root/unicodedata.normalize("NFD","home\u0301")
            nfc.mkdir()
            original=nfc/"Library/Caches/JetBrains/Kotlin/cli"
            original.mkdir(parents=True)
            aliases=(nfd/"Library/Caches/JetBrains/Kotlin/cli",
                     nfd/"Library/Caches/JetBrains/Kotlin/cli/child",
                     nfd/"Library/Caches/JetBrains/Kotlin",
                     nfc/"library/caches/jetbrains/kotlin/CLI")
            before=sorted(p.relative_to(root) for p in root.rglob("*"))
            # On APFS the alternate spelling may be the same inode. Even
            # on a case-sensitive host we test conservative Darwin policy.
            with patch.object(entry.sys,"platform","darwin"):
                for path in aliases:
                    with self.subTest(path=path),self.assertRaisesRegex(ValueError,"user default"):
                        entry.test_environment(project,{"HOME":str(nfc),entry.BOOTSTRAP:str(path)})
                    self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))
            if nfd.exists() and nfd.samefile(nfc):
                # Actual alias-capable volume: inode ancestry independently
                # excludes the physical alias even without spelling folding.
                with patch.object(entry,"cache_spelling",side_effect=lambda p:p):
                    for path in aliases[:3]:
                        with self.assertRaisesRegex(ValueError,"user default"):
                            entry.test_environment(project,{"HOME":str(nfc),entry.BOOTSTRAP:str(path)})
                self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))

    def test_default_resolution_loop_or_error_fails_closed(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);project=root/"project";project.mkdir()
            home=root/"home";home.mkdir()
            default=home/".cache/JetBrains/Kotlin/cli";default.parent.mkdir(parents=True)
            loop=root/"loop"
            default.symlink_to(loop,target_is_directory=True)
            loop.symlink_to(default,target_is_directory=True)
            env={"HOME":str(home),entry.BOOTSTRAP:str(root/"valid-cache")}
            before=sorted(p.relative_to(root) for p in root.rglob("*"))
            with self.assertRaisesRegex(ValueError,"cannot safely resolve"):
                entry.test_environment(project,env)
            self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))
            # Remove only the two test-owned links; simulate a metadata
            # permission failure on the now absent fake default path.
            default.unlink();loop.unlink()
            realpath=os.path.realpath
            def denied(path,*args,**kwargs):
                if Path(path)==default:raise PermissionError("synthetic metadata denial")
                return realpath(path,*args,**kwargs)
            before=sorted(p.relative_to(root) for p in root.rglob("*"))
            with patch.object(entry.os.path,"realpath",side_effect=denied):
                with self.assertRaisesRegex(ValueError,"cannot safely resolve"):
                    entry.test_environment(project,env)
            self.assertEqual(before,sorted(p.relative_to(root) for p in root.rglob("*")))

    def test_main_forwards_only_valid_isolated_cache_and_arguments(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);project=root/"project";project.mkdir()
            supplied={entry.BOOTSTRAP:str(root/"approved"),"HOME":str(root/"home")}
            with patch.object(entry,"ROOT",project), patch.object(entry.sys,"argv",["test-project.py","-p","jvm"]), \
                 patch.object(entry.os,"environ",supplied), patch.object(entry.subprocess,"call",return_value=7) as call:
                self.assertEqual(entry.main(),7)
                args,kwargs=call.call_args
                self.assertEqual(args[0],[str(project/("kotlin.bat" if os.name=="nt" else "kotlin")),"test","-p","jvm"])
                self.assertEqual(kwargs["env"][entry.BOOTSTRAP],str(root/"approved"))
                self.assertEqual(kwargs["env"]["PLAYWRIGHT_SKIP_BROWSER_GC"],"1")
                self.assertEqual(kwargs["cwd"],project)


if __name__ == "__main__":
    unittest.main()
