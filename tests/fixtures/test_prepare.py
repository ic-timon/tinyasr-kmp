"""Offline contract/negative tests; no model loading, network or device."""
import json
from pathlib import Path
import shutil
import struct
import tempfile
import unittest

from prepare import ROOT, prepare, wav_float32_mono16k


def chunk(kind, data):
    return kind + struct.pack("<I", len(data)) + data + b"\0" * (len(data) % 2)


def wave_bytes(samples, rate=16000, channels=1, tag=3, bits=32, extra_chunks=b""):
    block = channels * (bits // 8)
    fmt = struct.pack("<HHIIHH", tag, channels, rate, rate * block, block, bits)
    body = b"WAVE" + chunk(b"fmt ", fmt) + chunk(b"data", samples) + extra_chunks
    return b"RIFF" + struct.pack("<I", len(body)) + body


class WavContract(unittest.TestCase):
    def test_bit_preserving(self):
        pcm = struct.pack("<fff", -1.0, 0.0, 1.0)
        wave = wave_bytes(pcm, extra_chunks=chunk(b"JUNK", b"x"))
        decoded, metadata = wav_float32_mono16k(wave)
        self.assertEqual(decoded, pcm)
        self.assertEqual(metadata["frames"], 3)

    def test_formats_rejected(self):
        pcm = struct.pack("<ff", 0.5, 0.0)
        for wave in (wave_bytes(pcm, rate=44100),
                     wave_bytes(pcm, channels=2),
                     wave_bytes(pcm, tag=1),
                     wave_bytes(pcm, bits=16),
                     wave_bytes(pcm)[:-1],
                     wave_bytes(pcm, extra_chunks=chunk(b"data", pcm)),
                     wave_bytes(b"\0")):
            with self.subTest(wave=wave[:16]), self.assertRaises(ValueError):
                wav_float32_mono16k(wave)

    def test_invalid_float(self):
        for value in (float("nan"), float("inf"), -float("inf"), -1.01, 1.01):
            with self.subTest(value=value), self.assertRaisesRegex(ValueError, "non-finite or out-of-range"):
                wav_float32_mono16k(wave_bytes(struct.pack("<f", value)))


class OfflineManifest(unittest.TestCase):
    def test_repeated_outputs_and_silence(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            self.assertEqual(prepare(ROOT, root / "a"), 3)
            self.assertEqual(prepare(ROOT, root / "b"), 3)
            for file in (root / "a").iterdir():
                self.assertEqual(file.read_bytes(), (root / "b" / file.name).read_bytes())
            self.assertEqual((root / "a/silence.f32le").read_bytes(), b"\0" * 128000)
            with self.assertRaisesRegex(ValueError, "already exists"):
                prepare(ROOT, root / "a")

    def test_bad_audio(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            fixtures = root / "fixtures"
            shutil.copytree(ROOT, fixtures)
            file = fixtures / "audio/en.wav"
            data = bytearray(file.read_bytes())
            data[-8] ^= 1
            file.write_bytes(data)
            with self.assertRaisesRegex(ValueError, "source.*SHA-256 mismatch"):
                prepare(fixtures, root / "out")
            self.assertFalse((root / "out").exists())

    def test_reference_tamper(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            fixtures = root / "fixtures"
            shutil.copytree(ROOT, fixtures)
            file = fixtures / "manifest.json"
            manifest = json.loads(file.read_text())
            manifest["speech"][0]["reference"]["normalized"] += " tamper"
            file.write_text(json.dumps(manifest))
            with self.assertRaisesRegex(ValueError, "reference SHA-256 mismatch"):
                prepare(fixtures, root / "out")
            self.assertFalse((root / "out").exists())

    def test_invalid_language(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            fixtures = root / "fixtures"
            shutil.copytree(ROOT, fixtures)
            file = fixtures / "manifest.json"
            manifest = json.loads(file.read_text())
            manifest["speech"][0]["model"]["language"] = "zh-invalid"
            file.write_text(json.dumps(manifest))
            with self.assertRaisesRegex(ValueError, "invalid model language mapping"):
                prepare(fixtures, root / "out")
            self.assertFalse((root / "out").exists())

    def test_missing_audio(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            fixtures = root / "fixtures"
            shutil.copytree(ROOT, fixtures)
            (fixtures / "audio/yue.wav").unlink()
            with self.assertRaises(FileNotFoundError):
                prepare(fixtures, root / "out")
            self.assertFalse((root / "out").exists())


if __name__ == "__main__":
    unittest.main()
