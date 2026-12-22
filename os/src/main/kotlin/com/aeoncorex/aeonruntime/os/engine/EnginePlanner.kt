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

/** Why an engine is not in the plan. */
enum class SkipReason {
    /** This SDK version has no implementation of the engine yet. */
    NOT_IMPLEMENTED,

    /** The probe says the engine cannot be used on this device. */
    UNAVAILABLE,

    /** Only prerequisites are verified and the policy excludes unproven engines. */
    UNPROVEN_EXCLUDED,

    /** The policy does not list this engine for the current root state. */
    NOT_IN_POLICY,

    /** No probe was run for this engine. */
    NOT_PROBED,
}

data class PlannedEngine(val kind: EngineKind, val availability: EngineAvailability)

data class SkippedEngine(val kind: EngineKind, val reason: SkipReason, val detail: String)

/** Ordered engines to try, best first, with the reason every other engine was left out. */
data class EnginePlan(
    val rootAvailable: Boolean,
    val engines: List<PlannedEngine>,
    val skipped: List<SkippedEngine>,
) {
    /** The first choice, or null if no engine can be used. */
    val first: PlannedEngine? get() = engines.firstOrNull()
}

/**
 * Which engines to prefer, per root state.
 *
 * The default order follows `docs/architecture/vm-engines.md`: with root, a chroot is fastest; without root,
 * UML first, then QEMU software emulation, then PRoot (the lightest). Because UML and QEMU are not implemented
 * yet, [includeUnimplemented] is false by default, so today's plan is just PRoot, or chroot then PRoot.
 *
 * @property allowUnproven keep engines whose prerequisites are met but that have not been boot-tested.
 */
data class EnginePolicy(
    val rootedOrder: List<EngineKind>,
    val rootlessOrder: List<EngineKind>,
    val allowUnproven: Boolean = true,
    val includeUnimplemented: Boolean = false,
) {
    companion object {
        val Default = EnginePolicy(
            rootedOrder = listOf(EngineKind.CHROOT, EngineKind.PROOT, EngineKind.UML, EngineKind.QEMU),
            rootlessOrder = listOf(EngineKind.UML, EngineKind.QEMU, EngineKind.PROOT),
        )
    }
}

/** Turns probe results into an ordered [EnginePlan]. Pure: no I/O. */
class EnginePlanner(private val policy: EnginePolicy = EnginePolicy.Default) {

    fun plan(results: Map<EngineKind, EngineAvailability>, rootAvailable: Boolean): EnginePlan {
        val order = if (rootAvailable) policy.rootedOrder else policy.rootlessOrder
        val engines = ArrayList<PlannedEngine>()
        val skipped = ArrayList<SkippedEngine>()

        for (kind in order.distinct()) {
            val availability = results[kind]
            when {
                availability == null ->
                    skipped += SkippedEngine(kind, SkipReason.NOT_PROBED, "No probe was run.")
                !EngineCapabilities.of(kind).implemented && !policy.includeUnimplemented ->
                    skipped += SkippedEngine(kind, SkipReason.NOT_IMPLEMENTED, notImplementedDetail(availability))
                availability is EngineAvailability.Unavailable ->
                    skipped += SkippedEngine(kind, SkipReason.UNAVAILABLE, availability.detail)
                availability is EngineAvailability.Unproven && !policy.allowUnproven ->
                    skipped += SkippedEngine(kind, SkipReason.UNPROVEN_EXCLUDED, availability.reason)
                else -> engines += PlannedEngine(kind, availability)
            }
        }

        for (kind in EngineKind.values()) {
            if (kind in order) continue
            val availability = results[kind]
            skipped += if (availability is EngineAvailability.Unavailable) {
                SkippedEngine(kind, SkipReason.UNAVAILABLE, availability.detail)
            } else {
                SkippedEngine(kind, SkipReason.NOT_IN_POLICY, "Not listed for ${if (rootAvailable) "rooted" else "rootless"} devices.")
            }
        }
        return EnginePlan(rootAvailable, engines, skipped)
    }

    private fun notImplementedDetail(a: EngineAvailability): String {
        val prereq = when (a) {
            is EngineAvailability.Unavailable -> "prerequisites not met: ${a.detail}"
            is EngineAvailability.Unproven -> "prerequisites met"
            is EngineAvailability.Available -> "prerequisites met"
        }
        return "This SDK version has no engine implementation ($prereq)."
    }
}
