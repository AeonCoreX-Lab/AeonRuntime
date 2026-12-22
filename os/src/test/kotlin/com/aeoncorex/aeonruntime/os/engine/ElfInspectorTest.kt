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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ElfInspectorTest {

    @Test
    fun `reads cpu, type, interpreter and segment alignment of a 64-bit file`() {
        val info = ElfInspector.inspect(elf64())!!
        assertTrue(info.is64Bit)
        assertTrue(info.isAarch64)
        assertTrue(info.isExecutable)
        assertEquals("/system/bin/linker64", info.interpreter)
        assertEquals(listOf(0x4000L, 0x4000L), info.loadAlignments)
    }

    @Test
    fun `a static executable has no interpreter`() {
        val info = ElfInspector.inspect(elf64(type = ElfInfo.ET_EXEC, interpreter = null, loadAlignments = listOf(0x10000L)))!!
        assertNull(info.interpreter)
        assertEquals(listOf(0x10000L), info.loadAlignments)
    }

    @Test
    fun `page size support requires every segment to be aligned`() {
        val sixteen = ElfInspector.inspect(elf64(loadAlignments = listOf(0x4000L, 0x4000L)))!!
        assertTrue(sixteen.supportsPageSize(4096))
        assertTrue(sixteen.supportsPageSize(16384))

        val four = ElfInspector.inspect(elf64(loadAlignments = listOf(0x1000L, 0x1000L)))!!
        assertTrue(four.supportsPageSize(4096))
        assertFalse(four.supportsPageSize(16384))

        val mixed = ElfInspector.inspect(elf64(loadAlignments = listOf(0x4000L, 0x1000L)))!!
        assertFalse(mixed.supportsPageSize(16384))
    }

    @Test
    fun `a file with no loadable segment does not support any page size`() {
        val info = ElfInspector.inspect(elf64(loadAlignments = emptyList()))!!
        assertFalse(info.supportsPageSize(4096))
    }

    @Test
    fun `abi matching follows the machine field`() {
        val arm64 = ElfInspector.inspect(elf64(machine = ElfInfo.EM_AARCH64))!!
        assertTrue(arm64.matchesAbi("arm64-v8a"))
        assertFalse(arm64.matchesAbi("x86_64"))
        assertFalse(arm64.matchesAbi("armeabi-v7a"))
        assertFalse(arm64.matchesAbi("riscv64"))

        val x86 = ElfInspector.inspect(elf64(machine = ElfInfo.EM_X86_64))!!
        assertTrue(x86.matchesAbi("x86_64"))
        assertFalse(x86.matchesAbi("arm64-v8a"))
    }

    @Test
    fun `reads a 32-bit arm file`() {
        val info = ElfInspector.inspect(elf32())!!
        assertFalse(info.is64Bit)
        assertTrue(info.isArm32)
        assertTrue(info.matchesAbi("armeabi-v7a"))
        assertEquals(listOf(0x1000L), info.loadAlignments)
    }

    @Test
    fun `rejects data that is not a little-endian ELF file`() {
        assertNull(ElfInspector.inspect(ByteArray(0)))
        assertNull(ElfInspector.inspect("#!/bin/sh\necho hi\n".toByteArray()))
        val bigEndian = elf64().also { it[5] = 2 }
        assertNull(ElfInspector.inspect(bigEndian))
        val badClass = elf64().also { it[4] = 9 }
        assertNull(ElfInspector.inspect(badClass))
    }

    @Test
    fun `rejects a truncated file instead of throwing`() {
        val whole = elf64()
        assertNull(ElfInspector.inspect(whole.copyOf(40)))
        assertNull(ElfInspector.inspect(whole.copyOf(70)))   // header ok, program headers cut off
    }

    @Test
    fun `inspects a real file on disk and returns null for a missing one`() {
        val dir = Files.createTempDirectory("elf-test").toFile()
        val f = File(dir, "libx.so").also { it.writeBytes(elf64()) }
        val info = ElfInspector.inspect(f)
        assertNotNull(info)
        assertTrue(info!!.isAarch64)
        assertNull(ElfInspector.inspect(File(dir, "nope.so")))
        f.delete(); dir.delete()
    }
}
