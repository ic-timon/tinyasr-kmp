"""Inert development JAR receipt guard; never links or loads native code."""
import tempfile
import unittest
import zipfile
from pathlib import Path
import run


class JarGuard(unittest.TestCase):
    def test_exact_candidate_pair_and_mutations(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp); lib=root/run.LIBRARY
            lib.write_bytes(b"inert candidate byte fixture")
            sha="1"*64;key="2"*64
            manifest=(f"format=1\nplatform={run.TARGET}\nabi=10\nsize={lib.stat().st_size}\n"
                      f"sha256={run.b.digest(lib)}\narchiveKey={key}\narchiveSha256={sha}\n").encode("ascii")
            pair={run.PREFIX+run.LIBRARY:lib.read_bytes(),run.PREFIX+"manifest.txt":manifest}
            def jar(name,entries):
                p=root/(name+".jar")
                with zipfile.ZipFile(p,"w") as z:
                    for filename,body in entries.items():z.writestr(filename,body)
                return p
            run.inspect_jar(jar("ok",pair),lib,sha,key)
            for extra in ("other.dylib","models/model.tzf","JniTestBindings.class","../escape"):
                with self.assertRaises(ValueError):
                    run.inspect_jar(jar("bad"+str(len(extra)),{**pair,extra:b"inert"}),lib,sha,key)
            with self.assertRaises(ValueError):
                run.inspect_jar(jar("wrong",{**pair,run.PREFIX+"manifest.txt":manifest.replace(b"abi=10",b"abi=11")}),lib,sha,key)


if __name__=="__main__":
    unittest.main()
