#!/usr/bin/env python3
"""
Writes engines-manifest.json and SOURCE-OFFER.md for a directory of built engine artifacts.

The manifest records, for each file, its size and SHA-256, so an app can verify what it downloads, plus the
exact source commit and toolchain it was built from. SOURCE-OFFER.md states where the corresponding source for
the GPL-licensed components is, which whoever distributes the binaries must be able to provide.

Usage:
  make_manifest.py OUT_DIR [--built-at 2026-01-01T00:00:00Z]
Reads OUT_DIR/uml-build.env (written by uml/build-uml.sh) and describes OUT_DIR/libaeon_uml.so.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
from datetime import datetime, timezone

# Per artifact: what it is, and the licence of the code it was built from. The kernel's own licence is
# GPL-2.0 with the Linux syscall note; applications running inside the guest are not affected by it.
UML = {
    "file": "libaeon_uml.so",
    "kind": "uml-kernel",
    "description": "User-Mode Linux guest kernel (static aarch64 executable for Android)",
    "license": "GPL-2.0-only WITH Linux-syscall-note",
}


def sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_env(path: str) -> dict[str, str]:
    out: dict[str, str] = {}
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line and "=" in line and not line.startswith("#"):
                k, v = line.split("=", 1)
                out[k] = v
    return out


def build(out_dir: str, built_at: str) -> tuple[dict, str]:
    env = read_env(os.path.join(out_dir, "uml-build.env"))
    for key in ("UML_REPO", "UML_COMMIT", "NDK_VERSION", "API"):
        if not env.get(key):
            raise SystemExit(f"uml-build.env is missing {key}")
    f = os.path.join(out_dir, UML["file"])
    if not os.path.isfile(f):
        raise SystemExit(f"{f} not found")
    repo = env["UML_REPO"].removesuffix(".git")
    entry = {
        "file": UML["file"],
        "kind": UML["kind"],
        "description": UML["description"],
        "size": os.path.getsize(f),
        "sha256": sha256(f),
        "license": UML["license"],
        "source": {"repository": env["UML_REPO"], "commit": env["UML_COMMIT"],
                   "archive": f"{repo}/archive/{env['UML_COMMIT']}.tar.gz"},
        "build": {"ndk": env["NDK_VERSION"], "android_api": int(env["API"]),
                  "config": "arch/um/configs/arm64_defconfig + engines/uml/aeon-uml.config",
                  "script": "engines/uml/build-uml.sh"},
    }
    manifest = {"schema": 1, "built_at": built_at, "artifacts": [entry]}
    offer = f"""# Corresponding source for the engine binaries

These binaries are built from open-source code. Components licensed under the GPL are available in source form.

## {UML['file']} ({UML['description']})

- Licence: {UML['license']}
- Source repository: {env['UML_REPO']}
- Exact commit: `{env['UML_COMMIT']}`
- Source archive: {entry['source']['archive']}
- Built with Android NDK {env['NDK_VERSION']}, API level {env['API']}, using `engines/uml/build-uml.sh` and the
  configuration fragment `engines/uml/aeon-uml.config` from the AeonRuntime repository.
- SHA-256 of the binary: `{entry['sha256']}`

Whoever distributes an application containing these binaries should keep this notice with it and be able to
provide the source above on request. This file is information, not legal advice.
"""
    return manifest, offer


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("out_dir")
    ap.add_argument("--built-at", default=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"))
    a = ap.parse_args(argv)
    manifest, offer = build(a.out_dir, a.built_at)
    with open(os.path.join(a.out_dir, "engines-manifest.json"), "w", encoding="utf-8") as fh:
        json.dump(manifest, fh, indent=2); fh.write("\n")
    with open(os.path.join(a.out_dir, "SOURCE-OFFER.md"), "w", encoding="utf-8") as fh:
        fh.write(offer)
    print(f"wrote manifest for {len(manifest['artifacts'])} artifact(s) in {a.out_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
