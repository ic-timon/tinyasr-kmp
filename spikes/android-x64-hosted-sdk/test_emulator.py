"""Static owned AVD config checks; never starts emulator, ADB or KVM."""
import tempfile
import unittest
from pathlib import Path
from emulator import create_avd


class ConfigTests(unittest.TestCase):
    def fixture(self,root):
        sdk=root/"sdk"
        image=sdk/"system-images/android-36/default/x86_64"
        image.mkdir(parents=True)
        props=image/"source.properties"
        props.write_text("Pkg.Revision=2\nAndroidVersion.ApiLevel=36\nSystemImage.Abi=x86_64\nSystemImage.TagId=default\n")
        for filename in ("system.img","vendor.img","ramdisk.img","kernel-ranchu",
                         "build.prop","encryptionkey.img","advancedFeatures.ini","kernel_cmdline.txt"):
            (image/filename).write_text("inert")
        (image/"data").mkdir()
        (image/"data/empty_data_disk").touch()
        emulator=sdk/"emulator";emulator.mkdir();(emulator/"emulator").write_text("inert")
        avd=root/"avd";avd.mkdir(mode=0o700)
        return sdk,avd,props

    def test_exact_private_config_and_no_mutation_existing(self):
        with tempfile.TemporaryDirectory() as tmp:
            sdk,avd,_=self.fixture(Path(tmp).resolve())
            name="tinyasr_sdk_probe_123456abcdef"
            target=create_avd(sdk,avd,name)
            config=dict(line.split("=",1) for line in (target/"config.ini").read_text().splitlines())
            ini=dict(line.split("=",1) for line in (avd/(name+".ini")).read_text().splitlines())
            self.assertEqual(ini["path"],str(target));self.assertEqual(ini["target"],"android-36")
            self.assertEqual(config["image.sysdir.1"],"system-images/android-36/default/x86_64/")
            self.assertEqual(config["abi.type"],config["hw.cpu.arch"])
            for key in ("hw.audioInput","hw.audioOutput","hw.sdCard"):
                self.assertEqual(config[key],"no")
            for key in ("hw.camera.front","hw.camera.back"):
                self.assertEqual(config[key],"none")
            self.assertEqual(config["fastboot.forceColdBoot"],"yes")
            with self.assertRaisesRegex(ValueError,"already exists"):
                create_avd(sdk,avd,name)
            self.assertEqual((target/"config.ini").read_text().splitlines()[0],"avd.ini.encoding=UTF-8")

    def test_missing_modern_marker_no_legacy_fallback(self):
        with tempfile.TemporaryDirectory() as tmp:
            sdk,avd,props=self.fixture(Path(tmp).resolve())
            image=props.parent
            (image/"data/empty_data_disk").unlink()
            (image/"userdata.img").write_text("legacy")
            with self.assertRaisesRegex(ValueError,"expected pinned image file missing: data/empty_data_disk"):
                create_avd(sdk,avd,"tinyasr_sdk_probe_123456abcdef")
            self.assertEqual(list(avd.iterdir()),[])

    def test_wrong_image_never_creates_avd(self):
        with tempfile.TemporaryDirectory() as tmp:
            sdk,avd,props=self.fixture(Path(tmp).resolve())
            props.write_text(props.read_text().replace("x86_64","arm64-v8a"))
            with self.assertRaisesRegex(ValueError,"image revision/API/ABI"):
                create_avd(sdk,avd,"tinyasr_sdk_probe_123456abcdef")
            self.assertEqual(list(avd.iterdir()),[])


if __name__=="__main__":
    unittest.main()
