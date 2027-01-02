import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile

spec=importlib.util.spec_from_file_location("verify",Path(__file__).with_name("verify.py"))
verify=importlib.util.module_from_spec(spec);spec.loader.exec_module(verify)

class SourceClassifierTests(unittest.TestCase):
    def test_exact_source_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            (root/"src").mkdir();(root/"src@jvm").mkdir()
            (root/"src/A.kt").write_text("class A")
            (root/"src@jvm/B.kt").write_text("class B")
            jar=root/"sources.jar"
            def create(body,extra=False):
                with zipfile.ZipFile(jar,"w") as z:
                    z.writestr("commonMain/A.kt","class A")
                    z.writestr("jvmMain/B.kt",body)
                    if extra:z.writestr("models/hidden.bin",b"inert")
            create("class B")
            self.assertEqual(verify.verify_sources(jar,root,"jvm"),2)
            create("class C")
            with self.assertRaisesRegex(ValueError,"source JAR bytes differ"):
                verify.verify_sources(jar,root,"jvm")
            create("class B",True)
            with self.assertRaisesRegex(ValueError,"unexpected source JAR entries"):
                verify.verify_sources(jar,root,"jvm")

if __name__=="__main__":unittest.main()
