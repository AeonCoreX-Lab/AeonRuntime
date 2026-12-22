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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineCapabilitiesTest {

    @Test
    fun `only chroot requires root`() {
        assertEquals(listOf(EngineKind.CHROOT), EngineCapabilities.all.filter { it.requiresRoot }.map { it.kind })
    }

    @Test
    fun `only the vm style engines have a guest kernel`() {
        assertEquals(
            setOf(EngineKind.UML, EngineKind.QEMU),
            EngineCapabilities.all.filter { it.hasGuestKernel }.map { it.kind }.toSet(),
        )
    }

    @Test
    fun `engines do not claim the same isolation`() {
        val isolations = EngineCapabilities.all.map { it.isolation }
        assertEquals(isolations.size, isolations.toSet().size)
        assertEquals(Isolation.PATH_VIRTUALIZATION, EngineCapabilities.of(EngineKind.PROOT).isolation)
    }

    @Test
    fun `only proot and chroot are implemented today`() {
        assertTrue(EngineCapabilities.of(EngineKind.PROOT).implemented)
        assertTrue(EngineCapabilities.of(EngineKind.CHROOT).implemented)
        assertFalse(EngineCapabilities.of(EngineKind.UML).implemented)
        assertFalse(EngineCapabilities.of(EngineKind.QEMU).implemented)
    }

    @Test
    fun `usable means available or unproven`() {
        assertTrue(EngineAvailability.Available().usable)
        assertTrue(EngineAvailability.Unproven("x").usable)
        assertFalse(EngineAvailability.Unavailable(UnavailableReason.ROOT_REQUIRED, "x").usable)
    }
}
