# Universal runtime: how any app can use AeonRuntime (long-term design)

**Status: proposal. Nothing in this document is implemented.** Claims are labelled *verified* (checked against
a cited upstream source or this repository's code), or *unverified* (plausible, but not tested). Re-check the
upstream sources before relying on them; this was written in November 2026 and the upstream plans below date
from 2024–2025.

## 1. The problem, precisely

An app that embeds AeonRuntime can have **any** `applicationId` and may target a recent SDK (Google Play
requires this). Two independent constraints stop a Termux-style userland from working in such an app:

**P1. Execution (W^X).** An app targeting API 29 or later cannot `execve()` files in its own data directory;
only executables embedded in the APK and extracted to the native library directory are allowed. Termux avoids
this by targeting SDK 28. *Verified* ([Termux and Android 10][t10], [NLnet post][nlnet]). Android has raised the
minimum supported target SDK and plans to raise it again; Termux calls its SDK 28 exemption a risk. *Verified*
([NLnet post][nlnet]). Consequence: executables must travel inside the APK, not be installed at runtime.
A second route, `system_linker_exec` (run `/system/bin/linker64 <binary>`), exists, but Termux itself expects
Android to patch it and says it is not Play-policy compliant. *Verified* ([NLnet post][nlnet]).

**P2. Paths (prefix).** Termux packages hard-code `/data/data/com.termux/files/…`; upstream counts about 4000
build-time placeholders. Packages built for one package name cannot be mixed with another's. *Verified*
([NLnet post][nlnet], [Building packages][tbuild]). In this repository the prefix is the consumer's
`filesDir/usr` (`VirtualFileSystem`), and the `bootstrap-*` modules fetch the upstream bootstrap, which is
built for `com.termux` (`BootstrapFetchPlugin`: default repo `termux/termux-packages`; no `applicationId`
awareness). *Verified by reading the code.*

So a prebuilt bootstrap is **not** drop-in for other apps, and `pkg install` of new native packages cannot work
at runtime for a Play-compliant app. Both limits come from Android and from how Termux packages are built; no
AeonRuntime-only change removes them.

## 2. What upstream is already planning

The Termux team announced three grant-funded items in 2024 ([NLnet post][nlnet]): a `termux-core` library
(MIT) so external apps can use the Termux execution environment; an "APK Library File" (APKLF) design that puts
executables in the native library directory and symlinks them into the rootfs; and **Dynamic Variables**:
patch package sources to read paths from environment variables, and patch non-executable files at install time
(placeholders replaced by `dpkg`, using working default paths padded with extra `/` to the maximum path
length). Upstream states this should let a different package name run Termux-built packages without
recompiling, except for any embedded Termux names/URLs. *Verified (plan text).*

**Status of that work.** In the `termux-app` 0.118.0 source (checked November 2026, `targetSdk 28`,
`useLegacyPackaging true`) there is **no** Dynamic Variables mechanism, no `termux-core`, no APKLF and no
`linker64` trampoline: the app builds all paths from hard-coded constants, and `TermuxConstants` states that
binaries have the prefix compiled in and must be recompiled if the package name changes. *Verified against that
source snapshot.* That snapshot is only the app. The packages repository and the separate `termux-exec`
repository were not available, so work there is **unverified**: a 2025 issue in `termux-packages` still asks how
to implement Dynamic Variables ([#24407][i24407]), and I found no evidence of a released `termux-core`.
Check those repositories before planning around either.

## 3. Options

| Option | Any `applicationId`? | Play-compliant (target ≥ 29)? | `pkg install` at runtime? | Cost / risk |
|---|---|---|---|---|
| **A. Per-app bootstrap** (today's `bootstrap-builder`) | yes, but each app builds its own | only with executables moved into the APK | no (for native code) | hours of CI per consumer |
| **B. PRoot + distro rootfs** (`:os`) | yes: the guest sees `/`, so the host prefix is irrelevant | needs a prefix-independent PRoot shipped in the APK; guest binaries still live in app data (*unverified* that this runs on API 29+ devices) | yes inside the guest | runtime overhead; device matrix unknown |
| **C. Relocatable bootstrap we maintain** | yes | executables in the APK, data files patched at install | limited (data/scripts only) | we maintain a package-build fork and an apt repo |
| **D. Upstream Dynamic Variables + `termux-core`** | planned upstream | planned upstream (APKLF) | planned upstream | low for us, but timing is not ours |
| **E. Host app + IPC** | yes (one fixed prefix) | the host app has the same target-SDK problem | yes, in the host | user must install a second app; not "embedded" |
| **F. VM engine (UML or QEMU)** | yes: the guest has its own filesystem, so the host prefix is irrelevant | only the engine binaries need Android to execute them (from the native library directory); the guest is unrestricted. Stryker ships exactly this and targets SDK 37 (build file); not run by this project | yes, inside the guest | slow under TCG; UML needs a writable tmpfs; large artifacts; see [`vm-engines.md`](vm-engines.md) |

Not recommended: patching ELF binaries in place to a longer prefix. A longer string does not fit; Termux's own
plan uses same-length placeholders for exactly this reason.

## 4. Recommended architecture: runtime profiles plus an honest capability probe

No single option is universal today (option F, the VM engines, comes closest on paper and is analysed in
[`vm-engines.md`](vm-engines.md)). Make the SDK say so, and let an app pick the best available profile.

```
AeonRuntime (core)
 ├─ RuntimeCapabilities      what this app/device can do right now (probe, never assume)
 └─ RuntimeProfile           how the environment is provided
     ├─ DistroProot          option B: works for any applicationId; `:os`
     ├─ BundledBootstrap     option A: bootstrap built for THIS app; validated at build time
     ├─ RelocatableBootstrap option C or D, when it exists
     └─ HostService          option E, optional
```

`RuntimeCapabilities` would report, from real checks: target SDK, whether data-directory exec works, whether
the installed bootstrap's prefix matches `filesDir/usr`, which executables exist in `nativeLibraryDir`, whether
PRoot is present and runs. Apps (and the sample) would then show or hide features accordingly instead of
failing at run time. This builds on the engine-abstraction plan in
[`execution-engines.md`](execution-engines.md); a profile and an engine are related but not the same thing.

## 5. Phased plan with exit criteria

**Phase 0: make the limit explicit (docs and build checks, small).**
Document that the default `bootstrap-*` artifacts match only the upstream prefix; do not publish them as
general-purpose artifacts. Make the Gradle plugin fail the build if the fetched bootstrap was built for a
different package than the consumer's `applicationId`. No new marker is needed: `SYMLINKS.txt` inside the zip
already records the baked-in `/data/data/<package>/files/usr`, and `BootstrapInstaller` already reads it at run
time (`warnIfPrefixMismatch`). *Exit:* a mismatched build fails at build time instead of logging at run time.

**Phase 1: feasibility spike on real devices (no new product code).**
On devices spanning API 28, 30, 34 and the latest, with an app that targets the latest SDK, test:
(a) a static PRoot shipped as a native library running an Alpine or Debian rootfs; (b) the Termux bootstrap
executables placed in the native library directory and symlinked into the prefix (the APKLF idea);
(c) the `linker64` trampoline, as a diagnostic only. *Exit:* a published compatibility matrix. Until this
exists, "universal" claims would be speculation.

**Phase 2: choose the default universal path from the matrix.**
Most likely `DistroProot` as the default for apps that need to work anywhere, with `BundledBootstrap` as the
opt-in Termux-compatible mode. *Exit:* `RuntimeCapabilities` and profile selection in the SDK, with tests.

**Phase 3: relocation, decided by evidence.**
Choose between tracking upstream (option D) and maintaining a relocatable fork (option C). Criteria: has upstream
shipped Dynamic Variables; cost of a package-build fork (Termux published bootstrap releases every one to
four weeks in recent months); embedded Termux names and URLs in packages; apt repository hosting; and licences.
Option C design sketch, if chosen: build once with a placeholder prefix longer than any realistic prefix and
within the 127-byte shebang limit; at install time rewrite text files and NUL-terminated strings to the real
prefix, padding to the original length; run the same rewrite from a `dpkg` hook for packages installed later;
keep executables in the APK. This is the same family as upstream's plan and, from my knowledge and not
re-verified here, as the prefix-relocation used by Conda and Spack. Known risks: strings that are length-prefixed,
compressed or merged by the linker, and packages that embed the prefix in data files.

**Phase 4: converge with upstream.**
If `termux-core` exists and is usable, prefer to be a thin Kotlin SDK over it and contribute fixes, rather than
maintain a parallel runtime.

## 6. Decisions needed from the maintainers

1. Is "works in a Play-compliant app" a hard requirement? If yes, runtime `pkg install` of native packages is
   out of scope for the default profile.
2. Is maintaining a package-build fork acceptable, or should AeonRuntime wait for upstream?
3. Which devices and Android versions are the support target for Phase 1?

## Sources

- [Termux and Android 10][t10]
- [Termux selected for the NLnet NGI Mobifree grant (termux-core, APKLF, Dynamic Variables)][nlnet]
- [Building packages (termux-packages wiki)][tbuild]
- [Implementation guidance for Dynamic Variables, termux-packages issue 24407][i24407]

[t10]: https://github.com/termux/termux-packages/wiki/Termux-and-Android-10
[nlnet]: https://termux.dev/en/posts/general/2024/11/11/termux-selected-for-nlnet-ngi-mobifree-grant.html
[tbuild]: https://github.com/termux/termux-packages/wiki/Building-packages
[i24407]: https://github.com/termux/termux-packages/issues/24407
