"""Model/device-free regression for native binding declaration readback."""
import unittest
import check


class DexCheckTests(unittest.TestCase):
    @staticmethod
    def synthetic():
        classes = {
            check.descriptor(check.BINDINGS): [(name,signature,0x0111) for name,signature in check.NATIVE.items()],
            **{check.descriptor(name):[("<init>","(Ljava/lang/String;)V",0x10001)] for name in check.ERRORS},
            check.descriptor(check.ENTRY):[("onCreate","(Landroid/os/Bundle;)V",1),("onStart","()V",1)],
        }
        return classes

    def test_declarations_not_string_hits(self):
        lines=[]
        for name,methods in self.synthetic().items():
            lines.append(f"  Class descriptor  : '{name}'")
            for method,signature,flags in methods:
                lines.extend((f"      name          : '{method}'", f"      type          : '{signature}'",
                              f"      access        : 0x{flags:x} (FLAGS)"))
        classes=check.dex_classes("\n".join(lines))
        self.assertEqual(classes,self.synthetic())
        check.check_native(classes)

    def test_missing_renamed_or_non_native_refused(self):
        binding=check.descriptor(check.BINDINGS)
        for change in ("missing","bad-signature","not-native","renamed","duplicate"):
            classes=self.synthetic()
            if change=="missing":classes[binding].pop()
            elif change=="bad-signature":classes[binding][0]=(classes[binding][0][0],"()J",0x0111)
            elif change=="not-native":classes[binding][0]=(classes[binding][0][0],"()I",1)
            elif change=="renamed":classes["La;"]=classes.pop(binding)
            else:classes[binding].append(classes[binding][0])
            with self.assertRaises(ValueError):check.check_native(classes)
        classes=self.synthetic()
        classes[check.descriptor(check.ERRORS[0])]=[("<init>","()V",1)]
        with self.assertRaisesRegex(ValueError,"constructor"):check.check_native(classes)


if __name__=="__main__":
    unittest.main()
