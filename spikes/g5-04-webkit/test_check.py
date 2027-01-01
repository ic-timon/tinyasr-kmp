import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import check

class FixtureGuard(unittest.TestCase):
    def test_exact_bytes_and_alias_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve()
            p=root/"fixed.wasm"
            p.write_bytes(b"synthetic")
            with patch.object(check,"PINS",{"fixed.wasm":hashlib.sha256(b"synthetic").hexdigest()}), patch.object(check,"SCRIPTS",{}):
                self.assertEqual(check.verified_files(root)["/fixed.wasm"],p)
                p.write_bytes(b"changed")
                with self.assertRaisesRegex(ValueError,"fixture mismatch"):
                    check.verified_files(root)
                p.unlink()
                (root/"other").write_bytes(b"synthetic")
                p.symlink_to("other")
                with self.assertRaisesRegex(ValueError,"invalid exact fixture"):
                    check.verified_files(root)
