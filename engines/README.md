# Engine artifact pipeline

AeonRuntime's planned VM-style engines need executables that are **not** built by the Gradle build: a UML guest
kernel today, QEMU later. This folder builds them reproducibly in GitHub Actions and records what was built.
Design background: [`docs/architecture/vm-engines.md`](../docs/architecture/vm-engines.md).

## Status

| Artifact | Status |
|---|---|
| UML guest kernel `libaeon_uml.so` | **Configure step verified**, **compile step not yet run.** See below. |
| QEMU, `passt`, user-mode network glue | **Not started.** No recipe exists in the projects studied; they need to be written. |

Nothing here is published or released. The workflow only uploads workflow artifacts.

### What has and has not been verified

- **Verified (run for real):** `STOP_AFTER=config engines/uml/build-uml.sh` against the pinned commit
  `32e5e10b81d8882bdaf77b71e4106a941840c750`, using Ubuntu's clang 18 in place of the NDK. The port's
  `arm64_defconfig` applies, our fragment merges (both `STATIC_LINK` and `UML_NET_VECTOR` were off in the
  defconfig and are now on), `olddefconfig` keeps them, and the script's own option check passes. The resulting
  kernel is monolithic (no loadable modules), uniprocessor (`SMP` off), uses 16 KB guest pages and has
  `SECCOMP`, `HOSTFS` and `BLK_DEV_UBD` on. This took about 85 s, so it is cheap to repeat.
- **Not verified:** the compile and link against the Android NDK (bionic). The sandbox this was written in had
  one CPU core and no NDK, so the first CI run is the first real build and may need fixes. Neither is the
  resulting binary tested on a device: only a trial boot can show that UML runs.
- **Open question:** the default guest kernel has no module support. Whether guests need modules (for example
  for containers or USB gadgets) decides whether we need a second configuration.

## What gets built, and from what

- **UML kernel:** the arm64 UML port `zalexdev/linux-um-arm64` (GPL-2.0), pinned to a full commit SHA
  (default `32e5e10b81d8882bdaf77b71e4106a941840c750`, branch `um-arm64`). Built with the Android NDK (r27c) for
  `aarch64-linux-android30`, statically linked, using `arch/um/configs/arm64_defconfig` plus
  [`uml/aeon-uml.config`](uml/aeon-uml.config). The port's author says it is not maintained or upstreamed, so
  expect to fork it into the organisation before depending on it.
- The output is named `lib*.so` so that Android extracts it into the native library directory, the only place an
  app may execute files from. It is an executable, not a shared library.

## Scripts

| File | Purpose |
|---|---|
| `uml/build-uml.sh` | Fetches the pinned commit, configures, **checks that the options survived Kconfig's dependency rules**, builds, and verifies the result. Prints the options that block static linking if they do not survive. |
| `uml/aeon-uml.config` | Configuration fragment (static link, vector networking, no host-audio driver). |
| `verify_artifact.py` | Reads ELF headers: right CPU, executable, 16 KB segment alignment, static or the expected dynamic linker. Twin of the Kotlin `ElfInspector`. |
| `make_manifest.py` | Writes `engines-manifest.json` (size, SHA-256, source commit, toolchain) and `SOURCE-OFFER.md`. |
| `test_*.py` | Unit tests for the two Python tools: `python3 -m unittest discover -s engines -p 'test_*.py'`. |

## Running it

On GitHub: Actions, "Build engine artifacts", Run workflow (the pinned commit is the default). Locally, with an
NDK and the kernel's build dependencies (`bc flex bison libelf-dev libssl-dev`):

```bash
NDK=/path/to/android-ndk-r27c engines/uml/build-uml.sh
python3 engines/make_manifest.py out
```

## Licensing and provenance

- The kernel is GPL-2.0 (with the Linux syscall note). Whoever ships the binary must be able to provide the
  corresponding source; `make_manifest.py` writes the exact commit and build recipe into `SOURCE-OFFER.md`.
- These scripts are AeonRuntime's own (Apache-2.0). They were written from the port's own README and Kconfig, not
  copied from other Android UML projects.
- Packaging the binary into an app, and the notices that must accompany it, are the app's responsibility; see
  `KNOWN_ISSUES.md` B19.
