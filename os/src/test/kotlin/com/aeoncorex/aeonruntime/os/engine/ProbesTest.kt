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
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbesTest {

    private val goodMounts = "tmpfs /dev/shm tmpfs rw 0 0"

    /** A device on which UML's prerequisites are fully met. */
    private fun umlReadyEnv(): FakeProbeEnvironment = FakeProbeEnvironment(
        mountsText = goodMounts,
        writableDirs = setOf("/dev/shm"),
    ).also { it.putNativeLib("libaeon_uml.so", elf64()) }

    private fun qemuReadyEnv(): FakeProbeEnvironment = FakeProbeEnvironment().also {
        it.putNativeLib("libaeon_qemu.so", elf64())
        it.putDataFile("engines/qemu/Image")
    }

    private fun probe(p: EngineProbe, env: FakeProbeEnvironment, root: Boolean = false): EngineAvailability =
        runBlocking { p.probe(ProbeContext(env, root)) }

    private fun unavailable(a: EngineAvailability): EngineAvailability.Unavailable {
        assertTrue("expected Unavailable but was $a", a is EngineAvailability.Unavailable)
        return a as EngineAvailability.Unavailable
    }

    // ── PRoot / chroot ──────────────────────────────────────────────────────────────

    @Test
    fun `proot is available only when an executable is bundled`() {
        val env = FakeProbeEnvironment()
        assertTrue(probe(ProotProbe { true }, env) is EngineAvailability.Available)
        assertEquals(UnavailableReason.ARTIFACT_MISSING, unavailable(probe(ProotProbe { false }, env)).reason)
    }

    @Test
    fun `chroot needs root`() {
        val env = FakeProbeEnvironment()
        assertTrue(probe(ChrootProbe(), env, root = true) is EngineAvailability.Available)
        assertEquals(UnavailableReason.ROOT_REQUIRED, unavailable(probe(ChrootProbe(), env, root = false)).reason)
    }

    // ── UML ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `uml with every prerequisite met is unproven, never available`() {
        val a = probe(UmlProbe(), umlReadyEnv())
        assertTrue("was $a", a is EngineAvailability.Unproven)
        assertTrue((a as EngineAvailability.Unproven).notes.single().contains("/dev/shm"))
    }

    @Test
    fun `uml rejects a device whose primary abi is not arm64`() {
        val env = FakeProbeEnvironment(supportedAbis = listOf("x86_64", "arm64-v8a"))
        assertEquals(UnavailableReason.UNSUPPORTED_ARCHITECTURE, unavailable(probe(UmlProbe(), env)).reason)
    }

    @Test
    fun `uml rejects too little memory and too little storage`() {
        val lowMem = FakeProbeEnvironment(totalMemoryBytes = 512L * 1024 * 1024)
        assertEquals(UnavailableReason.INSUFFICIENT_MEMORY, unavailable(probe(UmlProbe(), lowMem)).reason)
        val lowDisk = FakeProbeEnvironment(freeBytes = 100L * 1024 * 1024)
        assertEquals(UnavailableReason.INSUFFICIENT_STORAGE, unavailable(probe(UmlProbe(), lowDisk)).reason)
    }

    @Test
    fun `uml reports a missing kernel executable`() {
        val env = FakeProbeEnvironment(mountsText = goodMounts, writableDirs = setOf("/dev/shm"))
        assertEquals(UnavailableReason.ARTIFACT_MISSING, unavailable(probe(UmlProbe(), env)).reason)
    }

    @Test
    fun `uml reports a kernel that is not marked executable`() {
        val env = FakeProbeEnvironment(mountsText = goodMounts, writableDirs = setOf("/dev/shm"))
        env.putNativeLib("libaeon_uml.so", elf64(), executable = false)
        assertEquals(UnavailableReason.ARTIFACT_NOT_EXECUTABLE, unavailable(probe(UmlProbe(), env)).reason)
    }

    @Test
    fun `uml reports a kernel built for the wrong cpu or not an elf file`() {
        val wrongCpu = FakeProbeEnvironment(mountsText = goodMounts, writableDirs = setOf("/dev/shm"))
        wrongCpu.putNativeLib("libaeon_uml.so", elf64(machine = ElfInfo.EM_X86_64))
        assertEquals(UnavailableReason.ARTIFACT_INCOMPATIBLE, unavailable(probe(UmlProbe(), wrongCpu)).reason)

        val notElf = FakeProbeEnvironment(mountsText = goodMounts, writableDirs = setOf("/dev/shm"))
        notElf.putNativeLib("libaeon_uml.so", "not an elf".toByteArray())
        assertEquals(UnavailableReason.ARTIFACT_INCOMPATIBLE, unavailable(probe(UmlProbe(), notElf)).reason)
    }

    @Test
    fun `uml reports a kernel aligned for 4 KB pages on a 16 KB device`() {
        val env = FakeProbeEnvironment(pageSizeBytes = 16384, mountsText = goodMounts, writableDirs = setOf("/dev/shm"))
        env.putNativeLib("libaeon_uml.so", elf64(loadAlignments = listOf(0x1000L)))
        val u = unavailable(probe(UmlProbe(), env))
        assertEquals(UnavailableReason.ARTIFACT_INCOMPATIBLE, u.reason)
        assertTrue(u.detail.contains("16384") && u.detail.contains("Exec format error"))
    }

    @Test
    fun `uml is fine with 16 KB aligned binaries on a 16 KB device`() {
        val env = FakeProbeEnvironment(pageSizeBytes = 16384, mountsText = goodMounts, writableDirs = setOf("/dev/shm"))
        env.putNativeLib("libaeon_uml.so", elf64(loadAlignments = listOf(0x4000L)))
        assertTrue(probe(UmlProbe(), env) is EngineAvailability.Unproven)
    }

    @Test
    fun `uml reports a device without a writable tmpfs and says qemu does not need it`() {
        val env = FakeProbeEnvironment(mountsText = goodMounts, writableDirs = emptySet())
        env.putNativeLib("libaeon_uml.so", elf64())
        val u = unavailable(probe(UmlProbe(), env))
        assertEquals(UnavailableReason.NO_WRITABLE_TMPFS, u.reason)
        assertTrue(u.detail.contains("QEMU"))
    }

    // ── QEMU ────────────────────────────────────────────────────────────────────────

    @Test
    fun `qemu with every prerequisite met is unproven, never available`() {
        assertTrue(probe(QemuProbe(), qemuReadyEnv()) is EngineAvailability.Unproven)
    }

    @Test
    fun `qemu does not need a tmpfs`() {
        val env = qemuReadyEnv().also { it.mountsText = null; it.writableDirs = emptySet() }
        assertTrue(probe(QemuProbe(), env) is EngineAvailability.Unproven)
    }

    @Test
    fun `qemu rejects low memory with a clear message`() {
        val env = FakeProbeEnvironment(totalMemoryBytes = 1024L * 1024 * 1024)
        val u = unavailable(probe(QemuProbe(), env))
        assertEquals(UnavailableReason.INSUFFICIENT_MEMORY, u.reason)
        assertTrue(u.detail.contains("1536") && u.detail.contains("1024"))
    }

    @Test
    fun `qemu needs its data files as well as its executable`() {
        val env = FakeProbeEnvironment().also { it.putNativeLib("libaeon_qemu.so", elf64()) }
        val u = unavailable(probe(QemuProbe(), env))
        assertEquals(UnavailableReason.ARTIFACT_MISSING, u.reason)
        assertTrue(u.detail.contains("guest kernel image"))
    }

    @Test
    fun `data files are not subject to elf checks`() {
        val env = FakeProbeEnvironment().also {
            it.putNativeLib("libaeon_qemu.so", elf64())
            it.putDataFile("engines/qemu/Image", "arbitrary bytes".toByteArray())
        }
        assertTrue(probe(QemuProbe(), env) is EngineAvailability.Unproven)
    }

    @Test
    fun `artifact names can be overridden`() {
        val custom = EngineArtifactSet(
            EngineKind.QEMU,
            listOf(EngineArtifact("libmyqemu.so", ArtifactLocation.NATIVE_LIBRARY_DIR, true, "custom QEMU")),
        )
        val env = FakeProbeEnvironment().also { it.putNativeLib("libmyqemu.so", elf64()) }
        assertTrue(probe(QemuProbe(artifacts = custom), env) is EngineAvailability.Unproven)
    }
}
