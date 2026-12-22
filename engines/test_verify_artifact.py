import os
import struct
import tempfile
import unittest

import verify_artifact as v

REAL_DIR = os.environ.get("AEON_REAL_BINARIES", "")  # optional: a directory holding real engine binaries


def elf64(machine=183, etype=3, interp="/system/bin/linker64", aligns=(0x4000, 0x4000)) -> bytes:
    ib = (interp.encode() + b"\x00") if interp else b""
    phnum = len(aligns) + (1 if ib else 0)
    phoff = 64
    interp_off = phoff + phnum * 56
    hdr = bytearray(b"\x7fELF" + bytes([2, 1, 1, 0]) + b"\x00" * 8)
    hdr += struct.pack("<HHIQQQIHHHHHH", etype, machine, 1, 0, phoff, 0, 0, 64, 56, phnum, 0, 0, 0)
    body = bytearray()
    if ib:
        body += struct.pack("<IIQQQQQQ", 3, 4, interp_off, 0, 0, len(ib), len(ib), 1)
    for a in aligns:
        body += struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 0x1000, 0x1000, a)
    return bytes(hdr + body + ib)


def chk(data, abi="arm64-v8a", page=16384, static=False, interp=None):
    return v.problems(v.parse(data), abi, page, static, interp)


class Verify(unittest.TestCase):
    def test_good_dynamic_pie(self):
        self.assertEqual(chk(elf64(), interp="/system/bin/linker64"), [])

    def test_good_static(self):
        self.assertEqual(chk(elf64(etype=2, interp=None, aligns=(0x10000,)), static=True), [])

    def test_parses_interpreter_and_alignments(self):
        e = v.parse(elf64())
        self.assertEqual(e.interpreter, "/system/bin/linker64")
        self.assertEqual(e.load_alignments, [0x4000, 0x4000])
        self.assertEqual((e.machine, e.etype, e.is64), (183, 3, True))

    def test_wrong_cpu(self):
        self.assertTrue(any("different CPU" in p for p in chk(elf64(machine=62))))

    def test_4k_alignment_fails_on_16k_but_passes_on_4k(self):
        data = elf64(aligns=(0x1000, 0x1000))
        self.assertTrue(any("Exec format error" in p for p in chk(data, page=16384)))
        self.assertEqual(chk(data, page=4096), [])

    def test_mixed_alignment_fails(self):
        self.assertTrue(chk(elf64(aligns=(0x4000, 0x1000))))

    def test_no_load_segment_fails(self):
        self.assertTrue(chk(elf64(aligns=())))

    def test_static_required_but_dynamic(self):
        self.assertTrue(any("static" in p for p in chk(elf64(), static=True)))

    def test_wrong_interpreter(self):
        self.assertTrue(any("interpreter" in p for p in chk(elf64(), interp="/lib/ld.so")))

    def test_not_executable_type(self):
        self.assertTrue(any("not an executable" in p for p in chk(elf64(etype=1))))

    def test_garbage_and_truncated_and_big_endian(self):
        self.assertEqual(chk(b"#!/bin/sh\n"), ["not a little-endian ELF file"])
        self.assertEqual(chk(elf64()[:40]), ["not a little-endian ELF file"])
        be = bytearray(elf64()); be[5] = 2
        self.assertEqual(chk(bytes(be)), ["not a little-endian ELF file"])

    def test_cli_exit_codes(self):
        with tempfile.TemporaryDirectory() as d:
            good = os.path.join(d, "good"); bad = os.path.join(d, "bad")
            with open(good, "wb") as fh:
                fh.write(elf64())
            with open(bad, "wb") as fh:
                fh.write(b"nope")
            self.assertEqual(v.main(["--interp", "/system/bin/linker64", good]), 0)
            self.assertEqual(v.main([bad]), 1)
            self.assertEqual(v.main([os.path.join(d, "missing")]), 2)

    @unittest.skipUnless(REAL_DIR and os.path.isdir(REAL_DIR), "set AEON_REAL_BINARIES to a directory of real engine binaries")
    def test_real_binaries(self):
        def read(name):
            with open(os.path.join(REAL_DIR, name), "rb") as fh:
                return fh.read()
        self.assertEqual(chk(read("libqemu.so"), interp="/system/bin/linker64"), [])
        self.assertEqual(chk(read("libuml.so"), static=True), [])


if __name__ == "__main__":
    unittest.main()
