import importlib.util
import io
import struct
import unittest
import warnings
import zipfile
from pathlib import Path

spec=importlib.util.spec_from_file_location("android_package",Path(__file__).with_name("android-package.py"))
a=importlib.util.module_from_spec(spec); spec.loader.exec_module(a)

def fake_elf(abi):
    data=bytearray(120)
    data[:7]=b"\x7fELF\x02\x01\x01"
    struct.pack_into("<HH",data,16,3,a.ABIS[abi][1])
    struct.pack_into("<Q",data,32,64)
    struct.pack_into("<HH",data,54,56,1)
    struct.pack_into("<I",data,64,1)
    struct.pack_into("<QQQ",data,96,len(data),len(data),16384)
    return bytes(data)

class AndroidPackageTest(unittest.TestCase):
    def setUp(self):
        self.native={p:fake_elf(abi) for p,abi in a.NATIVE.items()}
        self.jar={"tinyasr/internal/jni/JniBindings.class":b"\xca\xfe\xba\xbe not executed",
                  "tinyasr/internal/jni/AndroidRuntime.class":b"\xca\xfe\xba\xbe not executed",
                  "META-INF/MANIFEST.MF":b"Manifest-Version: 1.0\n",
                  "META-INF/tinyasr-kmp.kotlin_module":b"test metadata", **self.native}
        self.manifest=b'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.github.ictimon.tinyasr"><uses-sdk android:minSdkVersion="23"/></manifest>'

    def raw(self, jar=None):
        return a.zip_bytes({"AndroidManifest.xml":self.manifest,a.NESTED:a.zip_bytes(self.jar if jar is None else jar)})

    def test_deterministic_relocation(self):
        result=a.relocate(self.raw(),self.native)
        self.assertEqual(result,a.relocate(self.raw(),self.native))
        entries=a.read_zip(result)
        self.assertEqual(set(entries),a.AAR_INPUT|set(self.native)|{"proguard.txt"})
        self.assertEqual(entries["proguard.txt"],(a.ROOT/"native-build/android-consumer.pro").read_bytes())
        self.assertEqual({p:entries[p] for p in self.native},self.native)
        self.assertEqual(a.read_zip(entries[a.NESTED]),{p:v for p,v in self.jar.items() if p not in self.native})

    def test_malformed_native_set(self):
        for path in self.native:
            missing=dict(self.jar); missing.pop(path)
            with self.assertRaises(ValueError): a.relocate(self.raw(missing),self.native)
            bad=dict(self.jar); bad[path]=b"forged"
            with self.assertRaises(ValueError): a.relocate(self.raw(bad),self.native)
        bad={**self.jar,"jni/armeabi-v7a/libtinyasr-jni.so":b"extra"}
        with self.assertRaises(ValueError): a.relocate(self.raw(bad),self.native)
        bad={**self.jar,"tinyasr/runtime/macos-arm64/libtinyasr-jni.dylib":b"foreign"}
        with self.assertRaises(ValueError): a.relocate(self.raw(bad),self.native)
        bad=dict(self.jar)
        first,second=self.native
        bad[first],bad[second]=bad[second],bad[first]
        # Even if candidate digest map agrees, independent machine gate rejects.
        with self.assertRaises(ValueError): a.relocate(self.raw(bad),{p:bad[p] for p in self.native})

    def test_signed_duplicate_traversal_and_zip_collisions(self):
        for extra in ("META-INF/SIG-X","META-INF/CERT.RSA","../bad","/bad","bad\\path","jni","jni/arm64-v8a/libtinyasr-jni.so"):
            stream=io.BytesIO()
            with zipfile.ZipFile(stream,"w") as z:
                for p,v in self.jar.items(): z.writestr(p,v)
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore",UserWarning)
                    z.writestr(extra,b"bad")
            with self.assertRaises(ValueError): a.read_zip(stream.getvalue())

    def test_alignment_and_segment_bounds(self):
        sample=bytearray(next(iter(self.native.values())))
        struct.pack_into("<Q",sample,112,4096)
        with self.assertRaises(ValueError): a.elf(sample,"arm64-v8a")
        struct.pack_into("<Q",sample,112,16384)
        struct.pack_into("<Q",sample,96,1000)
        with self.assertRaises(ValueError): a.elf(sample,"arm64-v8a")

if __name__=="__main__": unittest.main()
