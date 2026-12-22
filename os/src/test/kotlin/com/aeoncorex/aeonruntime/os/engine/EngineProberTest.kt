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

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineProberTest {

    private fun prober(env: FakeProbeEnvironment, probes: List<EngineProbe>, policy: EnginePolicy = EnginePolicy.Default) =
        EngineProber(env, probes, policy)

    @Test
    fun `runs all probes and builds a plan`() = runBlocking {
        val env = FakeProbeEnvironment(rootAvailable = true)
        val report = prober(env, EngineProber.defaultProbes(prootPresent = { true })).probeAll()
        assertTrue(report.rootAvailable)
        assertEquals(EngineKind.values().toSet(), report.results.keys)
        assertTrue(report.results.getValue(EngineKind.CHROOT) is EngineAvailability.Available)
        assertEquals(listOf(EngineKind.CHROOT, EngineKind.PROOT), report.plan.engines.map { it.kind })
    }

    @Test
    fun `a rootless device with no proot has an empty plan today`() = runBlocking {
        val env = FakeProbeEnvironment(rootAvailable = false)
        val report = prober(env, EngineProber.defaultProbes(prootPresent = { false })).probeAll()
        assertFalse(report.rootAvailable)
        assertTrue(report.plan.engines.isEmpty())
        assertEquals(
            UnavailableReason.ARTIFACT_MISSING,
            (report.results.getValue(EngineKind.PROOT) as EngineAvailability.Unavailable).reason,
        )
    }

    @Test
    fun `a probe that throws is reported as probe failed and does not break the others`() = runBlocking {
        val boom = object : EngineProbe {
            override val kind = EngineKind.UML
            override suspend fun probe(ctx: ProbeContext): EngineAvailability = throw IllegalStateException("kaboom")
        }
        val env = FakeProbeEnvironment()
        val report = prober(env, listOf(ProotProbe { true }, boom)).probeAll()
        val failed = report.results.getValue(EngineKind.UML) as EngineAvailability.Unavailable
        assertEquals(UnavailableReason.PROBE_FAILED, failed.reason)
        assertTrue(failed.detail.contains("kaboom"))
        assertTrue(report.results.getValue(EngineKind.PROOT) is EngineAvailability.Available)
    }

    @Test
    fun `a failing root check is treated as not rooted`() = runBlocking {
        val env = FakeProbeEnvironment(rootThrows = true)
        val report = prober(env, listOf(ChrootProbe(), ProotProbe { true })).probeAll()
        assertFalse(report.rootAvailable)
        assertEquals(UnavailableReason.ROOT_REQUIRED, (report.results.getValue(EngineKind.CHROOT) as EngineAvailability.Unavailable).reason)
        assertEquals(listOf(EngineKind.PROOT), report.plan.engines.map { it.kind })
    }

    @Test
    fun `vm engine results are visible in the report even though they are not planned`() = runBlocking {
        val env = FakeProbeEnvironment(mountsText = "tmpfs /dev/shm tmpfs rw 0 0", writableDirs = setOf("/dev/shm"))
        env.putNativeLib("libaeon_uml.so", elf64())
        val report = prober(env, EngineProber.defaultProbes(prootPresent = { true })).probeAll()
        assertTrue(report.results.getValue(EngineKind.UML) is EngineAvailability.Unproven)
        assertEquals(listOf(EngineKind.PROOT), report.plan.engines.map { it.kind })
        assertEquals(SkipReason.NOT_IMPLEMENTED, report.plan.skipped.single { it.kind == EngineKind.UML }.reason)
    }
}
