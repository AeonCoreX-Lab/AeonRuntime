# VM engines (UML, QEMU), GPU acceleration, and the proposed `:os` rewrite

**Status: analysis and proposal. Nothing here is implemented.** Written November 2026. Every claim carries an
evidence label:

- *verified (Stryker source)*: read in the StrykerOSS 6.5.1 source snapshot supplied for this analysis;
- *verified (DroidVM source)*: read in the DroidVM source snapshot supplied for this analysis;
- *reported*: from release notes or user-filed issues, not from source;
- *unverified*: reasoned from general knowledge, not checked against a source or a device.

## 0. Evidence limits (read first)

Sources actually read:

- **StrykerOSS 6.5.1 source** (`com.zalexdev.stryker`, commit `7590566`, 2026-10-17). The supplied snapshot was
  compared with a fresh clone of `origin/main`: all 400 source files checked are identical. This includes the
  `engine/` package, `images/` build scripts and `stryker_manifest.json`. *verified (Stryker source)*.
- **The engine binaries bundled in that snapshot** (`libqemu.so`, `libuml.so`, `libpasst.so`, `libumnet.so`,
  `libslirp.so`), inspected structurally with `readelf` and `strings`, never executed. *verified (binary)*.
- **The `zalexdev/linux-um-arm64` repository README** (the UML kernel port Stryker uses), read through the GitHub
  API. Its test and benchmark claims are the author's own. *reported (UML port)*.
- **DroidVM source snapshot.** *verified (DroidVM source)*.
- Stryker release notes and user-filed issues, used only for failure reports. *reported*.

Not available, so unknown:

- **How Stryker's QEMU, `passt`, `umnet` and `libslirp` are built.** No recipe for them is in the repository. The
  `images/` folder has recipes for the VM kernel, UML kernel, root filesystem, `bash` and the USB/IP server only.
  DroidVM's QEMU, crosvm, virglrenderer and display bridge come from separate prebuilt repositories that were
  not in the snapshot.
- **Nothing was run on a device.** No performance or compatibility figure here was measured by this project.

## 1. Licensing constraint

DroidVM is GPL-3.0-or-later, with extra permissions that only allow relicensing for contribution to an upstream
project; they do not allow permissive redistribution. StrykerOSS is GPL-3.0. AeonRuntime is Apache-2.0.
**Do not copy or closely paraphrase code from either project into AeonRuntime.** Learning how a system works
and implementing it independently is fine; reproducing their code is not. Treat this document as a description of
public behaviour and design ideas only. QEMU, the Linux kernel (which includes UML) and some other components
have their own copyleft terms: shipping them with an SDK needs a legal review (source offers, aggregation).
This is not legal advice.

### 1.1 What StrykerOSS's own `THIRD-PARTY-NOTICES.md` shows (verified)

- Stryker is GPL-3.0 because it bundles a terminal emulator derived from NeoTerm and Termux's terminal library.
  The notices call it "the reason the combined work is GPLv3". (The `termux-app` repository is GPLv3-only, with
  some Apache-2.0 code from the original Android Terminal Emulator.)
- It separates **bundled source**, **bundled binaries**, an **in-guest payload**, **artifacts distributed by the
  project** and **runtime-downloaded tools**, and gives origin, licence and a note for each. It relies on "mere
  aggregation / separate program" for GPL binaries it executes (BusyBox GPL-2.0-only, QEMU GPL-2.0-only), offers
  corresponding source "on request", and reproduces the BSD-3 notice for `libslirp` in the release notes.
- **The file is out of date for 6.5.** It lists a Debian 6.12 kernel, but the 6.5 manifest ships a 7.2 kernel
  from a UML port tree, and the APK's native libraries include `libuml.so`, `libstub.so`, `libumnet.so`,
  `libpasst.so` and `libumusb.so`. None of `passt`, `umnet`, UML or the 7.2 kernel appears in the notices
  (0 matches). It also says all listed licences are GPLv3-compatible while listing GPL-2.0-only components; that
  is defensible only under the aggregation argument.
- Practical lesson: the notices must be generated from the real artifact inventory of each release, not
  written once.

**What this means if AeonRuntime ships engines (not legal advice):**

1. Whoever distributes an APK containing QEMU, a UML kernel, `passt` or a Debian image is the distributor and
   takes on the source-offer and notice obligations. For an SDK that is the **app developer**, so the SDK must
   make compliance easy: a notice generator and a source-offer template per engine release.
2. Keep engines as separate executables talking over sockets and file descriptors, as Stryker does, and keep the
   Apache-2.0 SDK free of linked GPL code.
3. **The UML kernel port is `zalexdev/linux-um-arm64`** (identified from the kernel version string
   `7.2.0-rc4-g8897487c5223`; GitHub's commit search resolves that hash to this repository). It is GPL-2.0, based
   on Linux 7.2-rc4 (the UML tree's `next` branch) with a linear 38-commit series on top, and its README says the
   author is **not maintaining it and not planning to take it through upstream review**. It is a one-person,
   out-of-tree fork. Adopting it means forking and maintaining it (rebasing, builds, testing); see section 2.1.
4. Do not inherit Stryker's offensive-security payloads or exploit proofs of concept; a general SDK should not
   bundle them.

## 2. How the engines work and where each can run

### 2.1 StrykerOSS (verified, source 6.5.1)

**Engines.** `EngineType` has three values: `CHROOT`, `ROOTLESS` (QEMU) and `UML`. All three share the
`GuestEngine` interface (below) and one Debian trixie root filesystem.

**Engine choice is a probe, then a plan.** `DeviceCapabilities.run` checks architecture (arm64 only), root,
memory (minimum 1.5 GB, comfortable 3 GB), free storage (minimum 2 GB, comfortable 6 GB) and network.
- **Root granted:** the plan is `[CHROOT]`. UML and QEMU are skipped ("not needed, root is available").
- **No root:** the plan is `[UML, ROOTLESS]`, UML first when its probe does not fail, QEMU second when storage
  allows. A user log shows "Plan: User Mode Linux → Rootless VM (QEMU)" and the rule that an engine counts as
  working only once the guest answers over SSH.
- Stryker therefore does **not** use a hypervisor on rooted devices: root means chroot, not a VM.

**Where the binaries run from.** QEMU is `libqemu.so`, plus `libslirp.so`; UML is `libuml.so`, `libstub.so`,
`libumnet.so`, `libpasst.so` and `libumusb.so`. All are executed straight from the app's native library
directory. `NativeExec` explains why in its own error text: a program may only run from the directory the APK's
native binaries are unpacked into; anywhere under the app's data directory is refused, and `chmod` does not
change that. It also names the failure "Exec format error" for binaries laid out for 4 KB pages on a 16 KB-page
device, so engine binaries must be linked for 16 KB pages on newer Android.
Large payloads (kernel `Image`, initrd, root filesystem, UML kernel) live in the app's files directory and are
data, not executed by Android.

**UML launch (verified).** Roughly: `umnet --passt <passt> --fwd 127.0.0.1/<hostport>:22 -- <linux-uml>
mem=<MB> panic=-1 con=null con0=fd:0,fd:1 stub_exe=<stub> seccomp=auto|off ncpus=<n> ubd0=<rootfs>
root=/dev/ubda rw init=/stryker-init stryker.share=<dir> firmware_class.path=…`.
- Networking is `passt` (a user-space network stack) wired to UML by a helper, with only an SSH port forwarded.
- UML runs in `seccomp` mode with a custom address-space stub executable, not the older ptrace mode.
- Guest memory is a file in `TMPDIR`. The code states that only **tmpfs** supports `MADV_REMOVE`, searches
  `/dev/shm`, `/tmp` and any writable tmpfs mount found in `/proc/mounts`, and otherwise reports "this device
  gives apps no writable tmpfs, so UML cannot run here; the QEMU engine does not need it". This is the cause of
  the `MADV_REMOVE ... -95` failures users filed (issue #123).
- `UmlProbe` starts the real kernel for up to 12 s with 64 MB and reads its console. Verdicts are
  `KERNEL_STARTS`, `UNPROVEN` and `BLOCKED` (for example, no writable tempdir, missing stub, execution refused).

**The UML kernel port (reported, from its README; not read as source).** `ARCH=um SUBARCH=arm64`: a kernel that
runs as an ordinary aarch64 process, with no root, KVM or hypervisor. Interception uses `PTRACE_SYSEMU`, with
cancellation and substitution paths for hosts that lack it, and a `SECCOMP` userspace mode (the README says it is
roughly 5x faster per syscall). It boots Alpine and Debian 12 with 4 KB and 16 KB guest pages, runs `dockerd`
(overlay2, cgroup v2), loads modules, uses `passt` over the vector `fd` transport, and passes a USB Wi-Fi dongle
through USB/IP. Limits it states: no 32-bit compat, **uniprocessor** (no SMP, no cpuset), guest vDSO time not
merged, Wi-Fi association untested. It builds statically with clang, for glibc or for bionic (Android NDK).
Tested on a Poco F3 (Android 15, host kernel 4.19, no `PTRACE_SYSEMU`) and a Galaxy S26 Ultra (Android 16,
host kernel 6.12). Related third-party projects found: `uml4termux`, `drolin`, `linux-um-arm64-gki`.

Author-reported benchmark (one phone, `adb shell`, pinned cores; microseconds per operation, median of 7
interleaved rounds): `getppid` syscall native 0.079, PRoot 0.166, UML 2.0; `openat` native 2.5, PRoot 28.0,
UML 4.5; `fork+exec` native 3196, PRoot 516, UML 1177; pure compute runs at native speed. Inside the Android app
the author measures about 1.9 us per syscall and compute about 18% slower. **Single-device, self-reported:
treat as indicative only.** Reading: UML is much slower than PRoot for the cheapest syscalls but much faster
for file-heavy calls, which is the opposite trade-off to PRoot's ptrace-per-syscall cost.

**QEMU launch (verified).** `qemu-system-aarch64 -nodefaults -M virt,gic-version=3`, then:
- accelerator: `-cpu host -accel kvm` only if `/dev/kvm` exists **and is writable by the app**; otherwise
  `-cpu max,sve=off,pmu=off,pauth=off -accel tcg,thread=multi|single,tb-size=N`. On normal apps that means TCG;
- direct kernel boot: `-kernel Image -initrd initrd.img -append "console=ttyAMA0 … mitigations=off …"`;
- disk `virtio-blk-pci` (optional iothread); network `-netdev user` (SLIRP) with `hostfwd` of one loopback port
  to the guest's SSH port, and later forwards added through QMP; `virtio-rng-pci`; a 9p share
  (`virtio-9p-pci`, mount tag `strykershare`); `qemu-xhci` for USB; serial and a `virtconsole` over Unix sockets;
  `-display none`; `-qmp unix:…,server,nowait`.
- **There is no GPU device at all** (`-display none`, no virtio-gpu). Stryker has no GPU acceleration.
- USB passthrough without root: the Android `UsbManager` opens the device, the file descriptor is passed to QEMU
  through QMP `add-fd`, then `device_add usb-host` uses `/dev/fdset/N` (verified in `UsbPassthroughManager`).
- Readiness: `SshBootWatch` polls the guest's SSH port with a 150 s boot timeout and a 420 s hard limit.
- A "safe profile" fallback (`aio=threads`, `cache=writeback`, legacy CPU, no virtio-rng, no fast boot) is
  used when a tuned boot fails.

**The engine interface (verified).** `GuestEngine` is what a real multi-engine SPI needed: `type()`,
`requiredArtifacts()` / `missing()` / `isInstalled()`, a `STOPPED | BOOTING | READY` status, `startBlocking`
with a boot listener, `stop` / `stopAndWait`, `exec`, `openStream`, `forwardPort` / `unforwardPort`, a `usb()`
handle, and `supports(Capability)` with `DISK_TUNING`, `TCG_TUNING`, `CPU_MODEL`, `SAFE_PROFILE`, `DISK_RESIZE`,
`USB_PASSTHROUGH`, `SECCOMP`. This is close to the `ExecutionEngine` sketch in
[`execution-engines.md`](execution-engines.md), plus artifacts, streaming exec and capabilities that the sketch
lacked.

**Artifacts (verified).** `stryker_manifest.json` lists each download with URL, byte size and SHA-256:
QEMU about 44 MB, UML kernel about 21 MB, kernel `Image` about 29 MB, initrd about 16 MB, compressed root
filesystem about 322 MB, `libslirp.so` about 1 MB, and a 2 KB UML stub. Local dev builds bundle them in the APK.

**Failure reports (reported, not from source).** Boot timeouts of 150–200 s under TCG on mid-range non-KVM phones
(issues #77, #115, #123); `libslirp` hitting about 65,500 memory maps and a rising descriptor count during heavy
scans, then a Scudo out-of-memory abort (issue #118); setup crashes on some OEM builds (issue #62).

### 2.2 DroidVM (verified, source snapshot)

- QEMU's accelerator is `kvm`, `gunyah`, or `tcg,thread=multi,tb-size=128`; crosvm supports KVM, Gunyah and
  GenieZone only (no software mode). Hypervisors are detected by checking for `/dev/kvm`, `/dev/gunyah`,
  `/dev/gzvm`.
- Everything is driven by a **root** daemon (uid 0). The setup flow has a root step that requires a root shell;
  VM disks and tools are also run through `su`. A broker binder hands display input sockets to the UI.
- The app requires Android 13+, root and a hypervisor-capable SoC.

### 2.3 Which engine on which device (proposed policy)

| Device class | First choice | Fallbacks |
|---|---|---|
| Rootless, writable tmpfs available | UML | QEMU (TCG), then PRoot (existing, lightest) |
| Rootless, no writable tmpfs | QEMU (TCG) | PRoot |
| Rooted | chroot (what Stryker does) | hardware-accelerated QEMU where a hypervisor node is usable, for isolation or GPU |
| Any app that targets a recent SDK | engine binaries shipped as native libraries | PRoot |

Selection must come from a **probe**, never from the device model, and an engine is "available" only after a
guest-level handshake succeeds, exactly as Stryker does it.

### 2.4 Why VM engines matter for the "any app" goal

Both universal-runtime constraints ([`universal-runtime.md`](universal-runtime.md)) disappear inside a VM:
only the engine binaries must be executed by Android (from the native library directory, as Stryker does),
while everything inside the guest, including `apt install` and any Linux binary, is unrestricted, and the guest
has its own filesystem, so the host package name and prefix do not matter. The cost is speed (TCG) or device
dependence (UML needs a writable tmpfs).

**Does this work for an app that targets a recent SDK?** Evidence says yes. Stryker 6.5.1 builds with
`compileSdk 37` and **`targetSdk 37`** (`minSdk 24`, `arm64-v8a` only, `jniLibs.useLegacyPackaging = true`), and ships
`libqemu.so` and the UML binaries in `jniLibs/`, executed from the native library directory (*verified in the
build file and the code*). Users report the rootless VM booting on Android 16 devices (issue #115, *reported*).
The UML port's README independently states that an app "may only execute from its own native library directory"
and that it was tested on Android 15 and 16 hosts (*reported*). Not verified by this project on any device.
An earlier draft of this document wrongly said Stryker targets SDK 28; that came from outdated project
information.

### 2.5 How StrykerOSS integrates QEMU (verified, source plus binary)

**Process model.** QEMU is an ordinary **child process**: `ProcessBuilder` runs `libqemu.so` straight from the native
library directory, with working directory set to the app's VM folder and
`LD_LIBRARY_PATH = <nativeLibraryDir>:<vm dir>:/system/lib64:/vendor/lib64`. Output is merged and pumped to a log
thread. It is not linked into the app and not driven over JNI. The VM runs inside a foreground service
(`RootlessService`, `specialUse|dataSync`, `START_STICKY`) so the process survives the UI.

**The binary (inspected, not run).** `libqemu.so` is QEMU **11.0.2**, an AArch64 PIE executable built for
**bionic** (interpreter `/system/bin/linker64`), 16 KB-aligned (`LOAD` alignment `0x4000`), stripped, 43.8 MB. Its
only shared dependencies are `libslirp.so`, `libz`, `libm`, `libdl`, `libc`, so glib, pixman and libusb are linked
statically. The device list includes `virtio-blk/net/rng/9p/serial/balloon`, `qemu-xhci`, `usb-host`, and the
`kvm` and `tcg` accelerators. `passt`, `umnet` and `libuml.so` are static executables; `libuml.so` is 21.5 MB.
A 16 KB-aligned, bionic-linked QEMU is therefore a proven build target, though the recipe is not public.

**Per-boot sequence (`attemptBoot`).**
1. Refuse to start if another guest engine is already running.
2. Hygiene: wait out any previous process, kill stray QEMU processes, remove stale sockets, verify the binaries
   are executable (`NativeExec.check`).
3. Claim a loopback host port for the guest's SSH (`GuestPort.claim`), grow the disk image if configured.
4. Probe the CPU model once by trial (`VmProbe`, section 2.1), build the argument list (`buildCommand`), start.
5. Loop once a second until a time limit: process still alive? guest answering? A log-stage detector
   (`VmBootStage`) recognises when the guest reached its agent but the agent is silent, and then logs in over the
   serial console to start the agent. Only an answering guest counts as booted.
6. On failure, translate the exit into an explanation (`describeExit`, `BootDiagnosis`) and, once, retry with a
   **safe profile** (`aio=threads`, `cache=writeback`, conservative CPU, no virtio-rng, no fast boot). The profile
   flag is stored, then cleared after the attempt.

**Guest channel.** A JSch SSH client over the loopback port forward, plus agent ports 1050 (exec), 1051
(terminal) and 1052 (PTY). The app's SSH public key reaches the guest **through the 9p share directory**: the
app writes it there and the guest picks it up. The share is `/sdcard/Stryker` when all-files access is granted,
otherwise the app-specific external directory, so no special permission is required for the control channel. If
neither is available the guest boots but the app cannot reach it, which is a fragile coupling.

**QMP is used sparingly:** `qmp_capabilities`, `query-status`, `system_powerdown`, `human-monitor-command`
(`hostfwd_add` / `hostfwd_remove` for later port forwards), and `add-fd`, `remove-fd`, `device_add`, `device_del`
for USB passthrough.

**Shutdown.** `system_powerdown` over QMP, wait 2.5 s, `destroy()`, wait 1.5 s, `destroyForcibly()`. USB devices
are detached first.

**Resources.** Defaults: 4 CPUs, 4096 MB RAM (capped to the device, reserving the larger of 1 GB or a quarter),
minimum 512 MB RAM and 8 GB disk. TCG uses multi-threaded translation with a translation-buffer size derived
from the RAM size.

**What it does not do.** No display device and no GPU (`-display none`); no firmware (direct `-kernel` boot, empty
`romfile`); no hypervisor on normal apps (`/dev/kvm` is used only if the app can write to it).

**Lessons for AeonRuntime (concepts only, no code reuse).**
- Run engines as child processes from the native library directory; keep a strict, one-engine-at-a-time rule.
- Make readiness a guest-level handshake with stage-labelled diagnostics, not "process started".
- Probe optional QEMU features by running them, and keep a safe-profile retry.
- Do not couple the control channel to a user-visible shared folder; prefer an app-private channel (for example a
  virtio-serial or vsock-style socket, or a one-shot key passed on the kernel command line).
- Ship engine binaries 16 KB-aligned from day one.

## 3. GPU acceleration in a VM (DroidVM, *verified*)

DroidVM models GPU use with three independent choices:

- **Mode:** none, OpenGL, Vulkan, or *native*.
- **Backend** (what the VM device is): 2D only, `virglrenderer`, or `gfxstream`.
- **Host provider** (what actually renders on the phone): EGL, GLES, ANGLE, the system Vulkan driver, **Turnip**
  (Mesa's Adreno driver), **PanVK** (Mesa's Mali driver), or **drm2kgsl**.

How each mode is wired:

| Mode | VM side | Host side |
|---|---|---|
| OpenGL (QEMU) | `virtio-gpu-gl-pci,blob=on` with `-display egl-headless` | virglrenderer on host EGL/GLES |
| gfxstream | crosvm `--gpu gfxstream,context-types=gfxstream-vulkan,vulkan=true,gles=true,pci-bar-size=…`; QEMU `virtio-gpu-rutabaga-pci` | guest runs Turnip (Vulkan) and Zink (GL on Vulkan); host-visible memory via `udmabuf`, extra pinning on Gunyah |
| Vulkan ("Venus") | virglrenderer Vulkan proxy | host Vulkan driver (system, Turnip or PanVK) |
| **Native** (DRM native context) | `context-types=drm`, guest runs the real Mesa driver over `vdrm` | virglrenderer translates the Adreno `msm` protocol to **KGSL ioctls** (`drm2kgsl`); nothing is remoted at the GL/Vulkan level. Needs `udmabuf` |

Display: the virtio-gpu scanout dmabuf is imported as a Vulkan image and blitted into an Android
`SurfaceControl` buffer; the transport is a negotiated ladder (CPU copy, GPU blit, zero-copy lent render target
for the native display, hardware video encoder for VNC), and a driver lacking required extensions silently falls
back to a CPU copy (*verified*). VNC is the other display path, with an H.264 rectangle option (*verified*).

**Everything above runs under a root daemon.** The setup requires a root shell, the daemon (uid 0) spawns QEMU or
crosvm and owns the input sockets, and a broker binder hands them to the UI (*verified*; how the daemon itself is
launched was not traced). QEMU's accelerator is
`kvm`, `gunyah` or `tcg,thread=multi` (*verified*); crosvm has no software mode.

### 3.1 What this means for rootless

- **No verified rootless path to a GPU-accelerated VM exists in the evidence gathered.** DroidVM's GPU stack
  depends on a hypervisor device, a root daemon and prebuilt renderers; none of that is available to a normal app.
  Stryker's VMs never enable a GPU device (verified), although its QEMU binary **contains** the QOM types
  `virtio-gpu-gl-pci`, `virtio-gpu-rutabaga-pci`, `virtio-vga-gl` and `vhost-user-gpu-pci`, virglrenderer code
  (`vrend_*` strings, so linked statically) and strings for `libEGL.so` and `libGLESv2.so` (so GL is likely loaded
  with `dlopen` from Android's own libraries). *Structural evidence only, never run:* it suggests a rootless
  `virtio-gpu-gl` experiment on top of TCG is technically possible, but the CPU would still be the bottleneck.
- Rootless VMs (UML, TCG QEMU) are CPU-bound, so even a working GPU path would not remove the main bottleneck.
  *Unverified:* UML can use vhost-user devices, which in principle could host a GPU backend; this is a research
  idea, not a known working setup.
- **Where rootless GPU is plausible:** processes that run on the *host* (PRoot or chroot-style userland) can use
  Android's own GL/Vulkan drivers directly, which is how Termux-style desktop setups reach the GPU on supported
  SoCs. *Unverified here;* test per device. The Adreno Turnip-over-KGSL route that DroidVM's native mode uses
  also targets the GPU device node rather than the hypervisor, so a rootless experiment is worth running.
- Treat GPU acceleration as an **optional capability reported by the probe**, never assumed.

## 4. Proposed `:os` architecture

The goal: a third-party app can embed a full Linux environment with AeonRuntime, build its own UI on top (or use
the optional GUI components), and work without root where possible. A full rewrite is justified only for the
engine layer; the PRoot/chroot runners and VNC pieces already exist and work as described in
[`execution-engines.md`](execution-engines.md).

```
:os
 ├─ engine/        RuntimeEngine SPI + capability model (this proposal)
 │   ├─ proot/     existing, adapted
 │   ├─ chroot/    existing, adapted (root)
 │   ├─ uml/       new (needs a writable tmpfs probe)
 │   └─ qemu/      new (TCG; hardware acceleration only behind a verified probe)
 ├─ probe/         EngineProbe: what can run here, with reasons
 ├─ guest/         GuestChannel: readiness, exec, streaming exec, port forwarding; SSH first (as Stryker)
 ├─ image/         rootfs images shared by all engines, integrity-checked
 ├─ net/           rootless networking: SLIRP for QEMU, passt for UML (both used by Stryker); no raw sockets assumed
 ├─ storage/       disks, overlays, 9p/shared directories
 ├─ privilege/     PrivilegeProvider: none | su | Shizuku  (no hard-coded `su`)
 ├─ display/       DisplayTransport ladder; VNC first; GUI components stay optional
 └─ artifact/      EngineArtifactProvider: executables as native libraries (16 KB-page aligned); kernel/rootfs as checksummed data
```

Design rules:

1. **Capability model first.** `EngineCapabilities` states root need, isolation level, GUI, GPU, networking mode,
   USB and snapshot support. Engines never imply equal isolation or privilege.
2. **Probe, then promote.** `EngineProbe` returns *available / unavailable + reason*; an engine is usable only
   after the guest handshake. Failures are stage-labelled (artifact, start, guest ready, channel, network).
3. **One rootfs, many engines**, as StrykerOSS reports, so tools behave the same everywhere.
4. **Artifacts are pluggable.** UML and QEMU need binaries that AeonRuntime cannot compile in the SDK build.
   Providing them is a separate pipeline (like the bootstrap), shipped as native libraries for Play-compliant apps.
5. **Privilege is injected**, not assumed; Shizuku and su are providers, neither implies full root.
6. **The core stays independent**; engines, GUI and AI remain optional modules.
7. **Lifecycle is explicit:** foreground service, memory budget, cleanup of processes, mounts and sockets, and a
   documented answer for Android killing background processes (reported in StrykerOSS issues).

## 5. Phased plan with exit criteria

1. **Capability model and probe** in `:os` (no new engines). **Implemented** in package
   `com.aeoncorex.aeonruntime.os.engine`: `EngineKind`, `EngineCapabilities`, `EngineAvailability`
   (`Available` / `Unproven` / `Unavailable` + reason), `EngineProbe` and the PRoot, chroot, UML and QEMU probes,
   `EnginePlanner` / `EnginePolicy`, `EngineProber`, plus `OsEnvironment.probeEngines(context)`. The probes check
   the failure modes found in section 2 (architecture, memory, storage, executable present, ELF CPU and
   16 KB segment alignment, writable tmpfs for UML). UML and QEMU probes can only say `Unproven`, and the default
   plan excludes engines this SDK cannot run yet, so today's plan is PRoot, or chroot then PRoot. 54 unit tests
   cover it; they were run locally against a JUnit-compatible runner and the ELF reader was checked against
   `readelf` on real binaries. The Android adapter (`AndroidProbeEnvironment`) is compiled only by CI.
   *Exit met:* existing engines report capabilities through the new API. Artifact names are provisional.
2. **Feasibility spike on real devices**, no product code: run a UML kernel and TCG QEMU with a Debian rootfs as
   an unrooted app on API 28, 30, 34 and latest; record boot time, memory, the `MADV_REMOVE` condition, and
   whether binaries run from the native library directory. *Exit:* a published matrix.
3. **Artifact pipeline** for UML and QEMU binaries (build, checksum, license notices). **Started:** `engines/`
   builds the UML kernel in GitHub Actions and writes a manifest (size, SHA-256, source commit, toolchain) and a
   source offer. Its configure step was verified against the real kernel tree; the NDK compile was not yet run.
   QEMU, `passt` and the user-mode network glue are not started. See [`engines/README.md`](../../engines/README.md).
4. **`UmlEngine` and `QemuEngine` (TCG)** behind the SPI, with `GuestChannel` over SSH and the fallback chain.
5. **Rooted acceleration:** hardware QEMU only after a probe of the hypervisor nodes; evaluate crosvm separately.
6. **Display and GPU research:** VNC baseline, then a measured rootless-GPU experiment on the host-process path.

## 6. Inputs that would make this analysis stronger

- Build recipes for Stryker's QEMU, `passt`, `umnet` and `libslirp`, and for DroidVM's prebuilts.
- Reading the `linux-um-arm64` patch series itself (only its README was read), to estimate fork-maintenance cost.
- Target devices and Android versions for the Phase 2 spike.
