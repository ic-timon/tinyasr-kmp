import unittest
from emulator_deps import missing_sonames,SO

class DiagnosticTest(unittest.TestCase):
    def test_known_soname_only(self):
        self.assertEqual(missing_sonames("error while loading shared libraries: libpulse.so.0: cannot open shared object file"),{"libpulse.so.0"})
        self.assertEqual(missing_sonames(" libX11-xcb.so.1 => not found\n libunknown.so.4 => not found"),{"libX11-xcb.so.1","libunknown.so.4"})
        self.assertNotIn("libunknown.so.4",SO)
        self.assertEqual(missing_sonames("permission denied /tmp/path"),set())

if __name__=="__main__":unittest.main()
