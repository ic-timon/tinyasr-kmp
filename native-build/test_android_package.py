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
        self.jar={"io/github/ictimon/tinyasr/internal/jni/JniBindings.class":b"\xca\xfe\xba\xbe not executed",
                  "io/github/ictimon/tinyasr/internal/jni/AndroidRuntime.class":b"\xca\xfe\xba\xbe not executed",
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

class PomContractTest(unittest.TestCase):
    group="org.tinyasr.g2check"
    version="0.0.1-g2-05"
    root="tinyasr-kmp"
    marker="<!-- do_not_remove: published-with-gradle-metadata -->"

    def actual_shape(self,module):
        suffix=module.removeprefix(self.root)
        libs={
            "": [(self.group,self.root+"-jvm",self.version,"compile")],
            "-android": [("org.jetbrains.kotlinx","kotlinx-serialization-json-jvm","1.11.0","runtime"),
                         ("org.jetbrains.kotlinx","kotlinx-coroutines-core-jvm","1.10.2","compile"),
                         ("org.jetbrains.kotlin","kotlin-stdlib","2.5.0","runtime"),
                         ("org.jetbrains.kotlin","kotlin-stdlib-jdk7","2.5.0","runtime"),
                         ("org.jetbrains.kotlin","kotlin-stdlib-jdk8","2.5.0","runtime")],
            "-jvm": [("org.jetbrains.kotlinx","kotlinx-serialization-json-jvm","1.11.0","runtime"),
                     ("org.jetbrains.kotlinx","kotlinx-coroutines-core-jvm","1.10.2","compile"),
                     ("org.jetbrains.kotlin","kotlin-stdlib","2.5.0","runtime")],
            "-macosarm64": [("org.jetbrains.kotlinx","kotlinx-serialization-json-macosarm64","1.11.0","runtime"),
                           ("org.jetbrains.kotlinx","kotlinx-coroutines-core-macosarm64","1.10.2","compile"),
                           ("org.jetbrains.kotlin","kotlin-stdlib","2.5.0","runtime")],
            "-iosarm64": [("org.jetbrains.kotlinx","kotlinx-serialization-json-iosarm64","1.11.0","runtime"),
                          ("org.jetbrains.kotlinx","kotlinx-coroutines-core-iosarm64","1.10.2","compile"),
                          ("org.jetbrains.kotlin","kotlin-stdlib","2.5.0","runtime")],
            "-iossimulatorarm64": [("org.jetbrains.kotlinx","kotlinx-serialization-json-iossimulatorarm64","1.11.0","runtime"),
                                   ("org.jetbrains.kotlinx","kotlinx-coroutines-core-iossimulatorarm64","1.10.2","compile"),
                                   ("org.jetbrains.kotlin","kotlin-stdlib","2.5.0","runtime")],
            "-wasm-js": [("org.jetbrains.kotlinx","kotlinx-serialization-json-wasm-js","1.11.0","runtime"),
                          ("org.jetbrains.kotlinx","kotlinx-coroutines-core-wasm-js","1.10.2","compile"),
                          ("org.jetbrains.kotlin","kotlin-stdlib-wasm-js","2.5.0","runtime")],
        }[suffix]
        packaging={"":"pom","-android":"aar","-jvm":None,"-macosarm64":"klib","-iosarm64":"klib","-iossimulatorarm64":"klib","-wasm-js":"klib"}[suffix]
        dependencies="".join("<dependency>"+"".join(f"<{tag}>{value}</{tag}>" for tag,value in
                    zip(("groupId","artifactId","version","scope"),d))+"</dependency>" for d in libs)
        return (f'<?xml version="1.0" encoding="UTF-8"?>'
                f'<project xmlns="http://maven.apache.org/POM/4.0.0">{self.marker}'
                f'<modelVersion>4.0.0</modelVersion><groupId>{self.group}</groupId>'
                f'<artifactId>{module}</artifactId><version>{self.version}</version>'
                +(f'<packaging>{packaging}</packaging>' if packaging else "")
                +f'<name>{self.root}</name><licenses><license><name>Apache License, Version 2.0</name>'
                '<url>https://www.apache.org/licenses/LICENSE-2.0</url></license></licenses>'
                f'<dependencies>{dependencies}</dependencies></project>')

    def verify(self,text,module):
        a.verify_pom(text.encode(), self.group,self.version,module)

    def test_all_known_pom_shapes_and_harmless_field_order(self):
        for module in (self.root,self.root+"-android",self.root+"-jvm",self.root+"-macosarm64",self.root+"-iosarm64",self.root+"-iossimulatorarm64",self.root+"-wasm-js"):
            text=self.actual_shape(module)
            self.verify(text,module)
            # Swap scalar fields; preserve dependency list order.
            old=f"<groupId>{self.group}</groupId><artifactId>{module}</artifactId>"
            new=f"\n  <artifactId> {module} </artifactId> <!-- harmless -->\n<groupId> {self.group} </groupId>\n"
            self.verify(text.replace(old,new),module)

    def test_coroutine_api_export_exact(self):
        deps = [a.dependency("org.jetbrains.kotlinx", "kotlinx-coroutines-core", "1.10.2")]
        graph = a.graph(self.group, self.version)
        # Actual six-target Apple commonized root metadata references all
        # three Kotlin deps; platform public JVM/Android/Wasm API remains
        # narrow. Exact order and version are deliberate, not a wildcard.
        self.assertEqual(graph[self.root]["metadataApiElements"]["dependencies"],
            [a.dependency("org.jetbrains.kotlinx", "kotlinx-serialization-json", "1.11.0"),
             *deps, a.dependency("org.jetbrains.kotlin", "kotlin-stdlib", "2.5.0")])
        for module, variant in ((self.root+"-android", "androidApiElements-published"),
                                (self.root+"-jvm", "jvmApiElements-published"),
                                (self.root+"-wasm-js", "wasmJsApiElements-published")):
            self.assertEqual(graph[module][variant]["dependencies"], deps)
        module = self.root+"-android"
        text = self.actual_shape(module).replace(
            "<artifactId>kotlinx-coroutines-core-jvm</artifactId><version>1.10.2</version><scope>compile</scope>",
            "<artifactId>kotlinx-coroutines-core-jvm</artifactId><version>1.10.2</version><scope>runtime</scope>")
        with self.assertRaisesRegex(ValueError, "POM dependency mismatch"):
            self.verify(text, module)

    def test_ios_native_leaf_exact_redirect_and_interop(self):
        graph = a.graph(self.group, self.version)
        for target, suffix, native in (("iosArm64","iosarm64","ios_arm64"),
                                       ("iosSimulatorArm64","iossimulatorarm64","ios_simulator_arm64")):
            module = self.root+"-"+suffix
            variant = target+"ApiElements-published"
            leaf = graph[module][variant]
            self.assertEqual(leaf["attributes"]["org.jetbrains.kotlin.native.target"], native)
            self.assertEqual(graph[self.root][variant]["available-at"]["module"], module)
            self.assertEqual({f["url"] for f in leaf["files"]},
                {f"{module}-{self.version}.klib", f"{module}-{self.version}-cinterop-tinyasr.klib"})

    def test_marker_presence_actual_direct_comment_only(self):
        text=self.actual_shape(self.root)
        for bad in ("","do_not_remove: published-with-gradle-metadata",
                    "<!-- fake do_not_remove: published-with-gradle-metadata -->",self.marker+self.marker):
            with self.assertRaises(ValueError): self.verify(text.replace(self.marker,bad),self.root)
        moved=text.replace(self.marker,"").replace("<licenses>","<licenses>"+self.marker)
        with self.assertRaises(ValueError): self.verify(moved,self.root)

    def test_pinned_gradle_unprefixed_element_contract(self):
        import re
        from xml.etree import ElementTree as ET
        text=self.actual_shape(self.root)
        ns='xmlns:m="http://maven.apache.org/POM/4.0.0"'
        prefixed=re.sub(r"<(/?)([A-Za-z][A-Za-z0-9]*)",r"<\1m:\2",text).replace("<m:project ","<m:project "+ns+" ",1)
        nested=text.replace("<groupId>","<m:groupId "+ns+">",1).replace("</groupId>","</m:groupId>",1)
        for candidate in (prefixed,nested):
            # XML namespace semantics are identical, but pinned Gradle
            # reader accepts unprefixed producer qnames only.
            self.assertEqual(ET.tostring(ET.fromstring(candidate)),ET.tostring(ET.fromstring(text)))
            with self.assertRaisesRegex(ValueError,"unsupported prefixed POM element"):
                self.verify(candidate,self.root)
        # Actual producer uses this prefixed schema-location attribute.
        attr='xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd"'
        self.verify(text.replace("<project ","<project "+attr+" ",1),self.root)
        self.verify(text.replace(f"<groupId>{self.group}</groupId>",f"<groupId><![CDATA[{self.group}]]></groupId>",1),self.root)

    def test_dependency_qualifiers_and_all_semantic_fields(self):
        module=self.root+"-android"
        text=self.actual_shape(module)
        for qualifier in ("<optional>true</optional>","<exclusions><exclusion/></exclusions>",
                          "<type>test-jar</type>","<classifier>sources</classifier>","<scope>provided</scope>",
                          "<systemPath>/tmp/foreign.jar</systemPath>"):
            with self.assertRaises(ValueError): self.verify(text.replace("</dependency>",qualifier+"</dependency>",1),module)
        for bad in (text.replace("<scope>runtime</scope>","<scope>compile</scope>",1),
                    text.replace("1.11.0","1.0.0",1),
                    text.replace("<modelVersion>4.0.0","<modelVersion>3.0.0",1),
                    text.replace("Apache License, Version 2.0","Other",1),
                    text.replace("<license>",'<license xml:lang="en">',1),
                    text.replace("<licenses>","<parent/><licenses>",1),
                    text.replace("<licenses>","<profiles/><licenses>",1),
                    text.replace("<licenses>","<distributionManagement/><licenses>",1),
                    text.replace("<licenses>","<dependencyManagement/><licenses>",1),
                    text.replace("<dependencies>",'<dependencies xmlns="urn:foreign">',1),
                    text.replace("<project ",'<project xml:base="https://example.invalid" ' ,1),
                    text.replace("<project ","<!DOCTYPE project [<!ENTITY x 'untrusted'>]><project ",1),
                    text.replace("<project ","<?foreign ignored?><project ",1)):
            with self.assertRaises(ValueError): self.verify(bad,module)

if __name__=="__main__": unittest.main()
