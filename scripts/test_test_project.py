import importlib.util
import tempfile
import subprocess
import sys
import os
import shutil
import unittest
from unittest.mock import patch
from pathlib import Path

spec = importlib.util.spec_from_file_location("test_project", Path(__file__).with_name("test-project.py"))
entry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(entry)


class IsolatedTestEnvironment(unittest.TestCase):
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
