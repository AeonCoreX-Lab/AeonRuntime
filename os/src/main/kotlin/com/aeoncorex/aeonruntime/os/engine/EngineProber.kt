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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Everything learned about the device: each engine's verdict, and the resulting plan. */
data class EngineReport(
    val rootAvailable: Boolean,
    val results: Map<EngineKind, EngineAvailability>,
    val plan: EnginePlan,
)

/**
 * Runs every probe and builds an [EngineReport]. Probes run in parallel on [Dispatchers.IO]. A probe that
 * throws is reported as [UnavailableReason.PROBE_FAILED] instead of failing the whole report.
 */
class EngineProber(
    private val env: ProbeEnvironment,
    private val probes: List<EngineProbe>,
    policy: EnginePolicy = EnginePolicy.Default,
) {
    private val planner = EnginePlanner(policy)

    suspend fun probeAll(): EngineReport {
        val root = try {
            env.isRootAvailable()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        val ctx = ProbeContext(env, root)
        val results = coroutineScope {
            probes.map { p ->
                async(Dispatchers.IO) {
                    p.kind to try {
                        p.probe(ctx)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        EngineAvailability.Unavailable(
                            UnavailableReason.PROBE_FAILED,
                            "${p.kind} probe failed: ${e.javaClass.simpleName}: ${e.message}",
                        )
                    }
                }
            }.awaitAll().toMap()
        }
        return EngineReport(root, results, planner.plan(results, root))
    }

    companion object {
        /** The standard probes. [prootPresent] is the existing runner's check for a bundled proot executable. */
        fun defaultProbes(
            prootPresent: () -> Boolean,
            artifacts: Map<EngineKind, EngineArtifactSet> = EngineArtifactDefaults.all,
        ): List<EngineProbe> = listOf(
            ProotProbe(prootPresent),
            ChrootProbe(),
            UmlProbe(artifacts[EngineKind.UML] ?: EngineArtifactDefaults.uml),
            QemuProbe(artifacts[EngineKind.QEMU] ?: EngineArtifactDefaults.qemu),
        )
    }
}
