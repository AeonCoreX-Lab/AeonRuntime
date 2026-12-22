#!/usr/bin/env python3
"""
Checks that an engine executable can run on an Android device, from its ELF headers alone.

It verifies the failure modes that matter for engine binaries packaged as native libraries:
  * built for the wrong CPU,
  * not an executable (or PIE) at all,
  * segments not aligned for the device page size (fails with "Exec format error" on 16 KB-page devices),
  * dynamically linked when a static binary is required, or linked against an unexpected interpreter.

This mirrors the Kotlin `ElfInspector` used by the app-side probes. It reads headers only; it does not run
the file and cannot prove the engine works.

Usage:
  verify_artifact.py --abi arm64-v8a --page-size 16384 [--static | --interp /system/bin/linker64] FILE...
Exit status: 0 = every file passed, 1 = a check failed, 2 = bad usage or unreadable file.
"""
from __future__ import annotations

import argparse
import struct
import sys
from dataclasses import dataclass, field

EM = {"arm64-v8a": 183, "x86_64": 62, "armeabi-v7a": 40}
ET_EXEC, ET_DYN = 2, 3
PT_LOAD, PT_INTERP = 1, 3


@dataclass
class Elf:
    is64: bool
    machine: int
    etype: int
    interpreter: str | None
    load_alignments: list[int] = field(default_factory=list)


def parse(data: bytes) -> Elf | None:
    """Parses little-endian ELF32/ELF64 headers; returns None if `data` is not such a file."""
    if len(data) < 20 or data[:4] != b"\x7fELF":
        return None
    cls, endian = data[4], data[5]
    if cls not in (1, 2) or endian != 1:
        return None
    is64 = cls == 2
    etype, machine = struct.unpack_from("<HH", data, 16)
    try:
        if is64:
            phoff, = struct.unpack_from("<Q", data, 32)
            phentsize, phnum = struct.unpack_from("<HH", data, 54)
            min_entry = 56
        else:
            phoff, = struct.unpack_from("<I", data, 28)
            phentsize, phnum = struct.unpack_from("<HH", data, 42)
            min_entry = 32
        if phnum == 0 or phnum > 256:
            return Elf(is64, machine, etype, None)
        if phentsize < min_entry:
            return None
        interp: str | None = None
        aligns: list[int] = []
        for i in range(phnum):
            off = phoff + i * phentsize
            if off + min_entry > len(data):
                return None
            if is64:
                ptype, = struct.unpack_from("<I", data, off)
                p_off, = struct.unpack_from("<Q", data, off + 8)
                p_filesz, = struct.unpack_from("<Q", data, off + 32)
                p_align, = struct.unpack_from("<Q", data, off + 48)
            else:
                ptype, = struct.unpack_from("<I", data, off)
                p_off, = struct.unpack_from("<I", data, off + 4)
                p_filesz, = struct.unpack_from("<I", data, off + 16)
                p_align, = struct.unpack_from("<I", data, off + 28)
            if ptype == PT_LOAD:
                aligns.append(p_align)
            elif ptype == PT_INTERP and 0 < p_filesz <= 4096 and p_off + p_filesz <= len(data):
                raw = data[p_off:p_off + p_filesz]
                interp = raw.split(b"\x00", 1)[0].decode("utf-8", "replace")
        return Elf(is64, machine, etype, interp, aligns)
    except struct.error:
        return None


def problems(elf: Elf | None, abi: str, page_size: int, static: bool, interp: str | None) -> list[str]:
    if elf is None:
        return ["not a little-endian ELF file"]
    out: list[str] = []
    want = EM.get(abi)
    if want is None:
        out.append(f"unknown ABI {abi!r}")
    elif elf.machine != want or elf.is64 != (abi != "armeabi-v7a"):
        out.append(f"built for a different CPU (e_machine={elf.machine}), expected {abi}")
    if elf.etype not in (ET_EXEC, ET_DYN):
        out.append(f"not an executable (e_type={elf.etype})")
    if not elf.load_alignments or any(a % page_size for a in elf.load_alignments):
        shown = [hex(a) for a in elf.load_alignments]
        out.append(f"segments {shown} are not all aligned to {page_size}-byte pages "
                   "(would fail with 'Exec format error' on such devices)")
    if static and elf.interpreter is not None:
        out.append(f"expected a static binary but it needs the dynamic linker {elf.interpreter}")
    if interp is not None and elf.interpreter != interp:
        out.append(f"expected interpreter {interp!r} but found {elf.interpreter!r}")
    return out


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--abi", default="arm64-v8a", choices=sorted(EM))
    ap.add_argument("--page-size", type=int, default=16384, help="largest device page size to support")
    g = ap.add_mutually_exclusive_group()
    g.add_argument("--static", action="store_true", help="require a statically linked executable")
    g.add_argument("--interp", help="require exactly this dynamic linker, e.g. /system/bin/linker64")
    ap.add_argument("files", nargs="+")
    args = ap.parse_args(argv)

    status = 0
    for path in args.files:
        try:
            with open(path, "rb") as fh:
                data = fh.read()
        except OSError as e:
            print(f"{path}: cannot read: {e}", file=sys.stderr)
            return 2
        elf = parse(data)
        errs = problems(elf, args.abi, args.page_size, args.static, args.interp)
        if errs:
            status = 1
            print(f"FAIL {path}")
            for e in errs:
                print(f"  - {e}")
        else:
            assert elf is not None
            kind = "static" if elf.interpreter is None else f"dynamic ({elf.interpreter})"
            print(f"ok   {path}: {args.abi}, {kind}, segment alignment "
                  f"{sorted({hex(a) for a in elf.load_alignments})}, {len(data):,} bytes")
    return status


if __name__ == "__main__":
    sys.exit(main())
