import hashlib
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from validation_inputs import PINNED, verified_bytes

ROOT=Path(__file__).resolve().parent
class ValidationEvidenceTest(unittest.TestCase):
    def test_host_and_app_pin_table_agree(self):
        text=(ROOT/"harness/RuntimeActivity.kt").read_text()
        self.assertEqual(dict(re.findall(r'    "([^"]+)" to "([0-9a-f]{64})"',text)),PINNED)

    def test_reject_wrong_bytes_and_symlink_before_transfer(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"fixture"
            path.write_bytes(b"public-test")
            expected=hashlib.sha256(b"public-test").hexdigest()
            self.assertEqual(verified_bytes(path,expected),b"public-test")
            with self.assertRaises(ValueError): verified_bytes(path,"0"*64)
            symlink=Path(tmp)/"link"; symlink.symlink_to(path)
            with self.assertRaises(ValueError): verified_bytes(symlink,expected)

    def test_synthetic_header_cannot_be_used_as_verified_upstream_header(self):
        header=ROOT/"synthetic-header/tinyasr.h"
        command=[sys.executable, str(ROOT/"test-reference-v2.py")]
        for flags,expected in ((["--header",str(header)],"pinned input digest mismatch"),
                               (["--synthetic-header","--header",str(header)],"not allowed with argument")):
            result=subprocess.run([*command,*flags],capture_output=True,text=True,timeout=10)
            self.assertEqual(result.returncode,2)
            self.assertIn(expected,result.stderr)
            self.assertNotIn("PASS actual v2 C trace writer",result.stdout)

    def test_recorded_same_device_exact_cross_host_strict_failure(self):
        results=ROOT/"results"
        cmd=[sys.executable,ROOT/"compare.py","--raw",results/"raw-events.jsonl","--direct",results,
             "--mac",ROOT.parent/"g1-01"/"results"]
        run=subprocess.run(cmd,capture_output=True,text=True)
        self.assertEqual(run.returncode,1)
        self.assertIn("SAME_DEVICE_RAW_PACKETS=PASS",run.stdout)
        self.assertIn("SAME_DEVICE_FINAL=PASS",run.stdout)
        self.assertIn("STRICT_MAC_FINAL=FAIL",run.stdout)
        self.assertEqual(run.stdout.count('"macFinalExact": false'),4)
        self.assertEqual(run.stdout,(results/"comparison.txt").read_text())
        repeat=subprocess.run([*cmd,"--report-only"],capture_output=True,text=True)
        self.assertEqual(repeat.returncode,0)
        self.assertEqual(repeat.stdout,run.stdout)
if __name__=="__main__": unittest.main()
