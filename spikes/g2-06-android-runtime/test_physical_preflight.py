"""Inert fake adb only; never spawn or discover actual devices."""
import json
import tempfile
import unittest
from pathlib import Path

import physical_preflight as p
from test_strict_compare import synthetic


class FakeAdb:
    def __init__(self, target):
        self.target = target
        self.server = True
        self.calls = []
        self.values = {
            ("get-serialno",): target.serial, ("get-state",): "device",
            ("get-devpath",): "usb:1-2",
            ("shell", "-T", "getprop", "ro.kernel.qemu"): "0",
            ("shell", "-T", "getprop", "sys.boot_completed"): "1",
            ("shell", "-T", "getprop", "ro.product.cpu.abi"): "arm64-v8a",
            ("shell", "-T", "getprop", "ro.build.version.sdk"): "36",
            ("shell", "-T", "getconf", "PAGE_SIZE"): "16384",
        }

    def read(self, argv):
        assert argv[:6] == self.target.selector
        self.calls.append(argv)
        return self.values[argv[6:]]

    def owns(self, pid, port):
        return self.server and (pid, port) == (self.target.server_pid, self.target.port)


class PhysicalPreflightTest(unittest.TestCase):
    def setUp(self):
        self.target = p.Target("TEST_USB_123", 5, 15040, 99, "a"*32, True)
        self.fake = FakeAdb(self.target)
        self.gate = p.DryGuard(self.target, self.fake.read, self.fake.owns)

    def test_refuse_missing_wrong_or_ambiguous_target(self):
        valid = dict(serial="TEST_USB_123", transport=5, port=15040, server_pid=99,
                     nonce="a"*32, dedicated=True)
        for k,v in (("serial",""),("serial","emulator-5554"),("serial","192.0.2.1:5555"),
                    ("serial","unsafe;cmd"),("transport",0),("port",5037),("server_pid",0),
                    ("nonce","../../escape"),("dedicated",False)):
            with self.subTest(k=k,v=v),self.assertRaises(ValueError):
                p.Target(**(valid|{k:v}))
        for key,value in ((("get-serialno",),"OTHER"),(("get-state",),"offline"),
                          (("get-state",),"device\ndevice"),(("get-devpath",),"local"),(("shell","-T","getprop","ro.kernel.qemu"),"1"),
                          (("shell","-T","getprop","ro.product.cpu.abi"),"x86_64")):
            fake = FakeAdb(self.target)
            gate = p.DryGuard(self.target, fake.read, fake.owns)
            fake.values[key] = value
            with self.subTest(key=key),self.assertRaises(ValueError):
                gate.preflight(package_absent=True,directory_absent=True)
            self.assertIsNone(gate.baseline)

    def test_identity_changed_during_probe(self):
        def moved(argv):
            response=self.fake.read(argv)
            if argv[6:] == ("shell","-T","getconf","PAGE_SIZE"):
                self.fake.values[("get-serialno",)] = "OTHER"
            return response
        guard=p.DryGuard(self.target,moved,self.fake.owns)
        with self.assertRaises(ValueError):
            guard.preflight(package_absent=True,directory_absent=True)
        self.assertIsNone(guard.baseline)

    def test_preexisting_unknown_terminal(self):
        for package,directory in ((False,True),(True,False),(None,True),(True,None)):
            fake=FakeAdb(self.target)
            gate=p.DryGuard(self.target,fake.read,fake.owns)
            with self.assertRaises(ValueError):
                gate.preflight(package_absent=package,directory_absent=directory)
            before=len(fake.calls)
            with self.assertRaises(ValueError):
                gate.preflight(package_absent=True,directory_absent=True)
            self.assertEqual(len(fake.calls),before)

    def test_changed_identity_is_sticky_even_if_restored(self):
        for field,bad in ((("get-serialno",),"OTHER"),(("shell","-T","getconf","PAGE_SIZE"),"4096")):
            fake=FakeAdb(self.target)
            gate=p.DryGuard(self.target,fake.read,fake.owns)
            gate.preflight(package_absent=True,directory_absent=True)
            gate.record_exclusive_success("directory")
            old=fake.values[field]
            fake.values[field]=bad
            with self.assertRaises(ValueError):gate.cleanup_intentions()
            fake.values[field]=old
            before=len(fake.calls)
            with self.assertRaises(ValueError):gate.cleanup_intentions()
            with self.assertRaises(ValueError):gate.record_exclusive_success("package")
            self.assertEqual(len(fake.calls),before)

    def test_lost_or_ambiguous_server_is_sticky(self):
        self.gate.preflight(package_absent=True,directory_absent=True)
        self.gate.record_exclusive_success("directory")
        self.fake.server=False
        before=len(self.fake.calls)
        with self.assertRaises(ValueError):self.gate.cleanup_intentions()
        self.fake.server=True
        with self.assertRaises(ValueError):self.gate.cleanup_intentions()
        with self.assertRaises(ValueError):self.gate.record_exclusive_success("package")
        self.assertEqual(len(self.fake.calls),before)
        ambiguous=p.DryGuard(self.target,self.fake.read,lambda *_:"unverified")
        with self.assertRaises(ValueError):
            ambiguous.preflight(package_absent=True,directory_absent=True)
        self.assertEqual(len(self.fake.calls),before)

    def test_lost_server_during_final_callback(self):
        serial_reads=0
        def last_read(argv):
            nonlocal serial_reads
            response=self.fake.read(argv)
            if argv[6:] == ("get-serialno",):
                serial_reads+=1
                if serial_reads==2:self.fake.server=False
            return response
        gate=p.DryGuard(self.target,last_read,self.fake.owns)
        with self.assertRaises(ValueError):
            gate.preflight(package_absent=True,directory_absent=True)
        self.assertEqual(serial_reads,2)
        self.assertIsNone(gate.baseline)
        self.fake.server=True
        before=len(self.fake.calls)
        with self.assertRaises(ValueError):
            gate.preflight(package_absent=True,directory_absent=True)
        self.assertEqual(len(self.fake.calls),before)

    def test_probe_callback_error_or_ambiguous_read_latches(self):
        for error in (RuntimeError("uncertain read"),KeyboardInterrupt(),None):
            def read(_):
                if error is not None:raise error
                return True
            gate=p.DryGuard(self.target,read,self.fake.owns)
            with self.assertRaises(type(error) if error is not None else ValueError):
                gate.preflight(package_absent=True,directory_absent=True)
            with self.assertRaises(ValueError):
                gate.preflight(package_absent=True,directory_absent=True)

    def test_interrupted_cleanup_only_confirmed_resources(self):
        self.gate.preflight(package_absent=True,directory_absent=True)
        self.gate.record_exclusive_success("directory")
        self.gate.interrupted("package")
        # Distinguish uncertainty from terminal target loss: a previously
        # confirmed independent resource is still a cleanup intention, but
        # no new admission is allowed even if that resource was never used.
        other=p.DryGuard(self.target,self.fake.read,self.fake.owns)
        other.preflight(package_absent=True,directory_absent=True)
        other.interrupted("package")
        before=len(self.fake.calls)
        with self.assertRaises(ValueError):other.record_exclusive_success("directory")
        self.assertEqual(len(self.fake.calls),before)
        self.assertEqual(self.gate.cleanup_intentions(), {
            "owned_package":None,"owned_directory":self.target.remote,"manual_review":["package"]})
        with self.assertRaises(ValueError):self.gate.record_exclusive_success("package")
        self.gate.interrupted("directory")
        self.assertEqual(self.gate.cleanup_intentions(), {
            "owned_package":None,"owned_directory":None,"manual_review":["directory","package"]})
        # All actual fake invocations were read-only, exact transport-scoped.
        self.assertTrue(all(c[:6]==self.target.selector and c[6:] in self.fake.values
                            for c in self.fake.calls))

    def test_full_trace_not_interrupted_or_truncated(self):
        rows = synthetic()
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"trace.jsonl"
            def write(items):
                path.write_text("".join(json.dumps(r)+"\n" for r in items))
            write(rows)
            self.assertEqual(p.checked_trace(path)["groups"],10)
            marker=path.with_name(path.name+".retrieval-error")
            marker.write_text("failed")
            with self.assertRaises(ValueError):p.checked_trace(path)
            marker.unlink()
            write(rows[:-1])
            with self.assertRaises(ValueError):p.checked_trace(path)
            write(rows[:1]+rows[2:])
            with self.assertRaises(ValueError):p.checked_trace(path)


if __name__=="__main__":
    unittest.main()
