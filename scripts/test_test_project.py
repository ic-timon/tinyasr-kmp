import importlib.util
import tempfile
import subprocess
import sys
import os
import unittest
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
            self.assertEqual(external["PLAYWRIGHT_BROWSERS_PATH"], "/shared/browser")

    def test_child_receives_isolated_environment(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            env = entry.test_environment(root, os.environ)
            result = subprocess.check_output(
                [sys.executable, "-c", "import os; print(os.environ['PLAYWRIGHT_BROWSERS_PATH']); print(os.environ['PLAYWRIGHT_SKIP_BROWSER_GC'])"],
                env=env, text=True,
            ).splitlines()
            self.assertEqual(result, [str(root.resolve() / ".test-cache/playwright"), "1"])

    def test_rejects_cache_symlink(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            other = root / "other"
            other.mkdir()
            (root / ".test-cache").symlink_to(other, target_is_directory=True)
            with self.assertRaises(ValueError):
                entry.test_environment(root, {})
            self.assertEqual(list(other.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
