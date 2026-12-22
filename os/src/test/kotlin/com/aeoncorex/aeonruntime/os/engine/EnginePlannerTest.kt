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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnginePlannerTest {

    private val ok = EngineAvailability.Available()
    private val unproven = EngineAvailability.Unproven("not boot-tested")
    private fun no(reason: UnavailableReason = UnavailableReason.ARTIFACT_MISSING, detail: String = "x") =
        EngineAvailability.Unavailable(reason, detail)

    private fun kinds(p: EnginePlan) = p.engines.map { it.kind }
    private fun skippedFor(p: EnginePlan, k: EngineKind) = p.skipped.single { it.kind == k }

    @Test
    fun `today a rootless device gets proot only because uml and qemu are not implemented`() {
        val results = mapOf(
            EngineKind.PROOT to ok, EngineKind.CHROOT to no(UnavailableReason.ROOT_REQUIRED),
            EngineKind.UML to unproven, EngineKind.QEMU to unproven,
        )
        val plan = EnginePlanner().plan(results, rootAvailable = false)
        assertEquals(listOf(EngineKind.PROOT), kinds(plan))
        assertEquals(SkipReason.NOT_IMPLEMENTED, skippedFor(plan, EngineKind.UML).reason)
        assertEquals(SkipReason.NOT_IMPLEMENTED, skippedFor(plan, EngineKind.QEMU).reason)
        assertEquals(SkipReason.UNAVAILABLE, skippedFor(plan, EngineKind.CHROOT).reason)
    }

    @Test
    fun `today a rooted device gets chroot then proot`() {
        val results = mapOf(EngineKind.PROOT to ok, EngineKind.CHROOT to ok, EngineKind.UML to unproven, EngineKind.QEMU to unproven)
        val plan = EnginePlanner().plan(results, rootAvailable = true)
        assertEquals(listOf(EngineKind.CHROOT, EngineKind.PROOT), kinds(plan))
        assertEquals(EngineKind.CHROOT, plan.first!!.kind)
    }

    @Test
    fun `once vm engines exist the rootless order is uml, qemu, proot`() {
        val policy = EnginePolicy.Default.copy(includeUnimplemented = true)
        val results = mapOf(EngineKind.PROOT to ok, EngineKind.UML to unproven, EngineKind.QEMU to unproven)
        val plan = EnginePlanner(policy).plan(results, rootAvailable = false)
        assertEquals(listOf(EngineKind.UML, EngineKind.QEMU, EngineKind.PROOT), kinds(plan))
    }

    @Test
    fun `an unavailable engine is skipped with its own reason and the next one is used`() {
        val policy = EnginePolicy.Default.copy(includeUnimplemented = true)
        val results = mapOf(
            EngineKind.UML to no(UnavailableReason.NO_WRITABLE_TMPFS, "no tmpfs"),
            EngineKind.QEMU to unproven, EngineKind.PROOT to ok,
        )
        val plan = EnginePlanner(policy).plan(results, rootAvailable = false)
        assertEquals(listOf(EngineKind.QEMU, EngineKind.PROOT), kinds(plan))
        val s = skippedFor(plan, EngineKind.UML)
        assertEquals(SkipReason.UNAVAILABLE, s.reason)
        assertEquals("no tmpfs", s.detail)
    }

    @Test
    fun `unproven engines can be excluded by policy`() {
        val policy = EnginePolicy.Default.copy(includeUnimplemented = true, allowUnproven = false)
        val results = mapOf(EngineKind.UML to unproven, EngineKind.QEMU to unproven, EngineKind.PROOT to ok)
        val plan = EnginePlanner(policy).plan(results, rootAvailable = false)
        assertEquals(listOf(EngineKind.PROOT), kinds(plan))
        assertEquals(SkipReason.UNPROVEN_EXCLUDED, skippedFor(plan, EngineKind.UML).reason)
    }

    @Test
    fun `an engine with no probe is reported as not probed`() {
        val plan = EnginePlanner().plan(mapOf(EngineKind.PROOT to ok), rootAvailable = false)
        assertEquals(SkipReason.NOT_PROBED, skippedFor(plan, EngineKind.UML).reason)
    }

    @Test
    fun `engines outside the policy for this root state are listed as not in policy`() {
        val results = mapOf(EngineKind.PROOT to ok, EngineKind.CHROOT to ok)
        val plan = EnginePlanner(EnginePolicy.Default).plan(results, rootAvailable = false)
        // chroot probe said Available, but a rootless policy does not list it.
        assertEquals(SkipReason.NOT_IN_POLICY, skippedFor(plan, EngineKind.CHROOT).reason)
    }

    @Test
    fun `no usable engine gives an empty plan and a null first choice`() {
        val results = mapOf(EngineKind.PROOT to no())
        val plan = EnginePlanner().plan(results, rootAvailable = false)
        assertTrue(plan.engines.isEmpty())
        assertNull(plan.first)
    }

    @Test
    fun `every engine kind appears exactly once across plan and skipped`() {
        val results = EngineKind.values().associateWith { ok }
        val plan = EnginePlanner(EnginePolicy.Default.copy(includeUnimplemented = true)).plan(results, true)
        val all = kinds(plan) + plan.skipped.map { it.kind }
        assertEquals(EngineKind.values().toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun `a custom order is respected and duplicates are ignored`() {
        val policy = EnginePolicy(
            rootedOrder = emptyList(),
            rootlessOrder = listOf(EngineKind.PROOT, EngineKind.PROOT),
        )
        val plan = EnginePlanner(policy).plan(mapOf(EngineKind.PROOT to ok), false)
        assertEquals(listOf(EngineKind.PROOT), kinds(plan))
    }
}
