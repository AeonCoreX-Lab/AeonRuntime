/*
 * AeonRuntime
 * Copyright (c) 2026 AeonCoreX-Lab / cybernahid-dev.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.aeoncorex.aeonruntime.os.engine

/** How strongly a guest is separated from the host. Engines are NOT interchangeable here. */
enum class Isolation {
    /** Same kernel, paths rewritten in user space (PRoot). Weakest separation. */
    PATH_VIRTUALIZATION,

    /** Same kernel, a real chroot as root. */
    HOST_KERNEL_CHROOT,

    /** Own guest kernel, running as a process on the host kernel. */
    GUEST_KERNEL_PROCESS,

    /** Own guest kernel on an emulated or virtualised machine. */
    GUEST_KERNEL_EMULATED,
}

/** How the guest reaches the network. */
enum class NetworkMode {
    /** The guest shares the host's network stack. */
    HOST_NETWORK,

    /** The guest has its own interface backed by a user-space network stack (no raw sockets assumed). */
    USER_MODE_STACK,
}

/**
 * Static facts about an engine kind. These do not depend on the device; what a device can actually run
 * is reported by [EngineAvailability].
 *
 * @property implemented whether this SDK version contains an engine implementation. UML and QEMU are
 *   planned (see `docs/architecture/vm-engines.md`); until they exist, the probes report only whether
 *   their prerequisites are met.
 */
data class EngineCapabilities(
    val kind: EngineKind,
    val requiresRoot: Boolean,
    val hasGuestKernel: Boolean,
    val isolation: Isolation,
    val network: NetworkMode,
    val implemented: Boolean,
    val summary: String,
) {
    companion object {
        fun of(kind: EngineKind): EngineCapabilities = when (kind) {
            EngineKind.PROOT -> EngineCapabilities(
                kind, requiresRoot = false, hasGuestKernel = false,
                isolation = Isolation.PATH_VIRTUALIZATION, network = NetworkMode.HOST_NETWORK,
                implemented = true,
                summary = "PRoot: rootless path virtualisation on the host kernel.",
            )
            EngineKind.CHROOT -> EngineCapabilities(
                kind, requiresRoot = true, hasGuestKernel = false,
                isolation = Isolation.HOST_KERNEL_CHROOT, network = NetworkMode.HOST_NETWORK,
                implemented = true,
                summary = "Real chroot through su: needs root, shares the host kernel.",
            )
            EngineKind.UML -> EngineCapabilities(
                kind, requiresRoot = false, hasGuestKernel = true,
                isolation = Isolation.GUEST_KERNEL_PROCESS, network = NetworkMode.USER_MODE_STACK,
                implemented = false,
                summary = "User-Mode Linux: rootless guest kernel as a process. Planned.",
            )
            EngineKind.QEMU -> EngineCapabilities(
                kind, requiresRoot = false, hasGuestKernel = true,
                isolation = Isolation.GUEST_KERNEL_EMULATED, network = NetworkMode.USER_MODE_STACK,
                implemented = false,
                summary = "QEMU software emulation (TCG), rootless. Hardware acceleration is not modelled. Planned.",
            )
        }

        /** Capabilities of every engine kind, in declaration order. */
        val all: List<EngineCapabilities> by lazy { EngineKind.values().map { of(it) } }
    }
}
