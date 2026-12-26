"""Exercise the same APK validation entry point as the release workflow."""
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile


VERIFY = Path(__file__).resolve().parents[1] / 'verify_apk.py'
MAP_LIB = 'lib/arm64-v8a/libmaplibre.so'


def library(machine=183, alignment=16384):
    # Minimal little-endian ELF64 fixture with one PT_LOAD program header.
    data = bytearray(64 + 56)
    data[:7] = b'\x7fELF\x02\x01\x01'
    struct.pack_into('<HHIQQ', data, 16, 3, machine, 1, 0, 64)
    struct.pack_into('<HHH', data, 52, 64, 56, 1)
    struct.pack_into('<IIQQQQQQ', data, 64, 1, 5, 0, 0, 0, len(data), len(data), alignment)
    return data


class ApkArchitectureTest(unittest.TestCase):
    def verify(self, libraries):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / 'app.apk'
            with zipfile.ZipFile(apk, 'w') as archive:
                archive.writestr('AndroidManifest.xml', b'fixture')
                archive.writestr('classes.dex', b'fixture')
                for name, content in libraries.items():
                    archive.writestr(name, content)
            return subprocess.run([sys.executable, str(VERIFY), str(apk)],
                                  capture_output=True, text=True)

    def test_arm64_map_library_passes(self):
        result = self.verify({MAP_LIB: library()})
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_missing_map_library_fails(self):
        for libraries in ({}, {'lib/arm64-v8a/other.so': library()}):
            with self.subTest(names=list(libraries)):
                result = self.verify(libraries)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(MAP_LIB, result.stderr)

    def test_additional_architectures_fail(self):
        for abi in ('armeabi-v7a', 'x86_64'):
            with self.subTest(abi=abi):
                result = self.verify({MAP_LIB: library(), f'lib/{abi}/other.so': library()})
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('arm64-v8a only', result.stderr)
                self.assertIn(abi, result.stderr)

    def test_directory_alone_does_not_prove_arm64(self):
        wrong_class = library()
        wrong_class[4] = 1  # ELFCLASS32
        for data in (wrong_class, library(machine=62)):  # EM_X86_64
            with self.subTest(elf_class=data[4], machine=data[18]):
                result = self.verify({MAP_LIB: data})
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('ARM64 ELF', result.stderr)

    def test_4kb_only_arm64_library_still_fails(self):
        self.assertNotEqual(self.verify({MAP_LIB: library(alignment=4096)}).returncode, 0)
