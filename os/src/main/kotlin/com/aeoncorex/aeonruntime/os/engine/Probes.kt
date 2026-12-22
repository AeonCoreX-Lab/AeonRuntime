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

/** Thresholds for the VM-style engines. Starting points, to be tuned by the device spike. */
data class VmThresholds(
    /** Minimum total device RAM. */
    val minTotalMemoryBytes: Long,
    /** Minimum free storage for the guest image and working files. */
    val minFreeStorageBytes: Long,
)

private const val MIB = 1024L * 1024L
private const val GIB = 1024L * MIB

/** PRoot: ready when a proot executable is bundled (the existing runner's own check). */
class ProotProbe(private val prootPresent: () -> Boolean) : EngineProbe {
    override val kind = EngineKind.PROOT

    override suspend fun probe(ctx: ProbeContext): EngineAvailability =
        if (prootPresent()) {
            EngineAvailability.Available(listOf("A proot executable is bundled."))
        } else {
            EngineAvailability.Unavailable(
                UnavailableReason.ARTIFACT_MISSING,
                "No proot executable is bundled. Add a bootstrap-<abi> module that ships one.",
            )
        }
}

/** chroot: ready when root access is available. */
class ChrootProbe : EngineProbe {
    override val kind = EngineKind.CHROOT

    override suspend fun probe(ctx: ProbeContext): EngineAvailability =
        if (ctx.rootAvailable) {
            EngineAvailability.Available(listOf("Root access (su) is available."))
        } else {
            EngineAvailability.Unavailable(UnavailableReason.ROOT_REQUIRED, "A real chroot needs root access, which is not available.")
        }
}

/**
 * User-Mode Linux prerequisites: 64-bit ARM, enough memory, runnable kernel executable, and a writable tmpfs.
 * It never reports [EngineAvailability.Available]: only a trial boot can prove UML works.
 */
class UmlProbe(
    private val artifacts: EngineArtifactSet = EngineArtifactDefaults.uml,
    private val thresholds: VmThresholds = VmThresholds(minTotalMemoryBytes = 1 * GIB, minFreeStorageBytes = 1 * GIB),
    private val supportedAbis: Set<String> = setOf("arm64-v8a"),
) : EngineProbe {
    override val kind = EngineKind.UML

    override suspend fun probe(ctx: ProbeContext): EngineAvailability {
        val env = ctx.env
        checkBasics(env, supportedAbis, thresholds)?.let { return it }
        ArtifactChecks.firstProblem(env, artifacts)?.let { return it }
        val tmpfs = TmpfsFinder(env).find()
            ?: return EngineAvailability.Unavailable(
                UnavailableReason.NO_WRITABLE_TMPFS,
                "This device gives the app no writable tmpfs, which UML needs for guest memory. " +
                    "A QEMU engine does not need it.",
            )
        return EngineAvailability.Unproven(
            "Prerequisites are met but no trial boot has been run.",
            listOf("Guest memory directory: ${tmpfs.directory.path} (tmpfs at ${tmpfs.mountPoint})."),
        )
    }
}

/**
 * QEMU (software emulation) prerequisites: 64-bit ARM, memory, storage, and runnable files.
 * It never reports [EngineAvailability.Available]: only a guest handshake can prove QEMU works.
 */
class QemuProbe(
    private val artifacts: EngineArtifactSet = EngineArtifactDefaults.qemu,
    private val thresholds: VmThresholds = VmThresholds(minTotalMemoryBytes = 1536 * MIB, minFreeStorageBytes = 2 * GIB),
    private val supportedAbis: Set<String> = setOf("arm64-v8a"),
) : EngineProbe {
    override val kind = EngineKind.QEMU

    override suspend fun probe(ctx: ProbeContext): EngineAvailability {
        val env = ctx.env
        checkBasics(env, supportedAbis, thresholds)?.let { return it }
        ArtifactChecks.firstProblem(env, artifacts)?.let { return it }
        return EngineAvailability.Unproven(
            "Prerequisites are met but no guest has been booted.",
            listOf("Software emulation (TCG) is expected to be slow on phones."),
        )
    }
}

private fun checkBasics(
    env: ProbeEnvironment,
    supportedAbis: Set<String>,
    t: VmThresholds,
): EngineAvailability.Unavailable? {
    val primary = env.supportedAbis.firstOrNull()
    if (primary == null || primary !in supportedAbis) {
        return EngineAvailability.Unavailable(
            UnavailableReason.UNSUPPORTED_ARCHITECTURE,
            "This engine supports ${supportedAbis.joinToString()} but the device's primary ABI is ${primary ?: "unknown"}.",
        )
    }
    if (env.totalMemoryBytes < t.minTotalMemoryBytes) {
        return EngineAvailability.Unavailable(
            UnavailableReason.INSUFFICIENT_MEMORY,
            "Needs at least ${t.minTotalMemoryBytes / MIB} MiB of RAM; the device has ${env.totalMemoryBytes / MIB} MiB.",
        )
    }
    val free = env.freeStorageBytes(env.filesDir)
    if (free < t.minFreeStorageBytes) {
        return EngineAvailability.Unavailable(
            UnavailableReason.INSUFFICIENT_STORAGE,
            "Needs at least ${t.minFreeStorageBytes / MIB} MiB of free storage; ${free / MIB} MiB is free.",
        )
    }
    return null
}
