"""Exact LLVM mnemonic regression, no Wasm toolchain dependency."""
import importlib.util
import unittest
from pathlib import Path

spec=importlib.util.spec_from_file_location("wasm_build",Path(__file__).with_name("wasm-build.py"))
wasm=importlib.util.module_from_spec(spec);spec.loader.exec_module(wasm)

class DisassemblyTest(unittest.TestCase):
    def test_only_instruction_mnemonics(self):
        wasm.check_disassembly("00000010 <atomic.fence>:\n  12: fd 00 00 00  \tv128.load\t0\n")
        with self.assertRaisesRegex(ValueError,"missing SIMD"):
            wasm.check_disassembly("00000010 <v128.load>:\n  12: 01  \tnop\n")

    def test_forbidden_instructions_even_if_unused(self):
        valid="  12: fd 00 00 00  \tv128.load\t0\n"
        for mnemonic in ("atomic.fence","memory.atomic.wait32","memory.atomic.notify",
                         "i32.atomic.rmw.add","i64.atomic.load","i8x16.relaxed_swizzle",
                         "f32x4.relaxed_madd","i32x4.relaxed_trunc_f32x4_s"):
            with self.subTest(mnemonic=mnemonic),self.assertRaisesRegex(ValueError,"forbidden Wasm"):
                wasm.check_disassembly(valid+f"  16: fe 03 00  \t{mnemonic}\n")

if __name__=="__main__":unittest.main()
