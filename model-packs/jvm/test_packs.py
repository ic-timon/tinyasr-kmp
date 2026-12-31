import tempfile
import unittest
from pathlib import Path

from packs import outside_checkout, stage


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


if __name__ == "__main__":
    unittest.main()
