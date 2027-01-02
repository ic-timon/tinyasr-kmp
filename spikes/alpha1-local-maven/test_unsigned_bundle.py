from pathlib import Path
import tempfile
import unittest
from unsigned_bundle import documentation,hash_file

class DocumentationPointerTest(unittest.TestCase):
    def test_deterministic_exclusive(self):
        with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
            root=Path(tmp)
            a=root/"a.jar";b=root/"b.jar"
            documentation(a);documentation(b)
            self.assertEqual(hash_file(a),hash_file(b))
            with self.assertRaises(FileExistsError):documentation(a)
            self.assertEqual(hash_file(a),hash_file(b))

if __name__=="__main__":unittest.main()
