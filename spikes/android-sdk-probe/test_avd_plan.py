import hashlib
import tempfile
import unittest
from pathlib import Path
from avd_plan import plan

class DryPlanTest(unittest.TestCase):
    def test_no_writes_and_fail_closed(self):
        with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
            root=Path(tmp).resolve(); apk=root/"synthetic.apk"; apk.write_bytes(b"synthetic digest only")
            digest=hashlib.sha256(apk.read_bytes()).hexdigest()
            args=[root,apk,digest,"tinyasr_sdk_probe_abc12345","127.0.0.1:5561",15037,5560]
            before=set(root.iterdir());result=plan(*args)
            self.assertEqual(result["status"],"DRY_ONLY_LIVE_OWNERSHIP_AND_OWNER_OPT_IN_REQUIRED")
            self.assertEqual(set(root.iterdir()),before)
            for index,bad in ((2,"0"*64),(3,"personal"),(4,"emulator-5560"),(4,"127.0.0.1:5555"),(5,5037),(5,5561),(6,5561)):
                wrong=args.copy();wrong[index]=bad
                with self.assertRaises(ValueError):plan(*wrong)
            (root/"avd").symlink_to(root)
            with self.assertRaises(ValueError):plan(*args)
