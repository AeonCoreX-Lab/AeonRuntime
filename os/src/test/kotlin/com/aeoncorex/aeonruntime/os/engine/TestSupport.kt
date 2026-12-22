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

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/** A configurable device for probe tests. Directories are real temporary directories. */
class FakeProbeEnvironment(
    override val supportedAbis: List<String> = listOf("arm64-v8a"),
    override val pageSizeBytes: Int = 4096,
    override val totalMemoryBytes: Long = 8L * 1024 * 1024 * 1024,
    var freeBytes: Long = 64L * 1024 * 1024 * 1024,
    var mountsText: String? = null,
    var writableDirs: Set<String> = emptySet(),
    var rootAvailable: Boolean = false,
    var rootThrows: Boolean = false,
) : ProbeEnvironment {
    private val base: File = Files.createTempDirectory("aeon-engine-test").toFile().also { it.deleteOnExit() }
    override val nativeLibraryDir: File = File(base, "lib").also { it.mkdirs() }
    override val filesDir: File = File(base, "files").also { it.mkdirs() }

    override fun freeStorageBytes(dir: File): Long = freeBytes
    override fun readTextOrNull(path: String): String? = if (path == "/proc/mounts") mountsText else null
    override fun canWriteDirectory(dir: File): Boolean = dir.path in writableDirs
    override suspend fun isRootAvailable(): Boolean {
        if (rootThrows) throw IllegalStateException("su exploded")
        return rootAvailable
    }

    /** Writes [bytes] to the native library directory and marks it executable (as Android does). */
    fun putNativeLib(name: String, bytes: ByteArray, executable: Boolean = true): File {
        val f = File(nativeLibraryDir, name)
        f.writeBytes(bytes)
        f.setExecutable(executable)
        return f
    }

    fun putDataFile(relative: String, bytes: ByteArray = byteArrayOf(1)): File {
        val f = File(filesDir, relative)
        f.parentFile.mkdirs()
        f.writeBytes(bytes)
        return f
    }
}

/** Builds a minimal little-endian ELF64 image with the given program headers. */
fun elf64(
    machine: Int = ElfInfo.EM_AARCH64,
    type: Int = ElfInfo.ET_DYN,
    interpreter: String? = "/system/bin/linker64",
    loadAlignments: List<Long> = listOf(0x4000L, 0x4000L),
): ByteArray {
    val interpBytes = interpreter?.let { (it + "\u0000").toByteArray(Charsets.UTF_8) }
    val phnum = loadAlignments.size + (if (interpBytes != null) 1 else 0)
    val phoff = 64
    val interpOffset = phoff + phnum * 56
    val total = interpOffset + (interpBytes?.size ?: 0)
    val b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    b.put(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0))
    b.position(16)
    b.putShort(type.toShort()); b.putShort(machine.toShort()); b.putInt(1)
    b.putLong(0); b.putLong(phoff.toLong()); b.putLong(0)                // e_entry, e_phoff, e_shoff
    b.putInt(0); b.putShort(64); b.putShort(56); b.putShort(phnum.toShort())
    b.putShort(0); b.putShort(0); b.putShort(0)
    b.position(phoff)
    if (interpBytes != null) {
        b.putInt(3); b.putInt(4)                                          // PT_INTERP, PF_R
        b.putLong(interpOffset.toLong()); b.putLong(0); b.putLong(0)
        b.putLong(interpBytes.size.toLong()); b.putLong(interpBytes.size.toLong()); b.putLong(1)
    }
    for (a in loadAlignments) {
        b.putInt(1); b.putInt(5)                                          // PT_LOAD, PF_R|PF_X
        b.putLong(0); b.putLong(0); b.putLong(0)
        b.putLong(0x1000); b.putLong(0x1000); b.putLong(a)
    }
    if (interpBytes != null) { b.position(interpOffset); b.put(interpBytes) }
    return b.array()
}

/** Builds a minimal little-endian ELF32 image (one PT_LOAD). */
fun elf32(machine: Int = ElfInfo.EM_ARM, type: Int = ElfInfo.ET_DYN, align: Long = 0x1000L): ByteArray {
    val phoff = 52
    val b = ByteBuffer.allocate(phoff + 32).order(ByteOrder.LITTLE_ENDIAN)
    b.put(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 1, 1, 1, 0))
    b.position(16)
    b.putShort(type.toShort()); b.putShort(machine.toShort()); b.putInt(1)
    b.putInt(0); b.putInt(phoff); b.putInt(0)                             // e_entry, e_phoff, e_shoff
    b.putInt(0); b.putShort(52); b.putShort(32); b.putShort(1)
    b.putShort(0); b.putShort(0); b.putShort(0)
    b.position(phoff)
    b.putInt(1); b.putInt(0); b.putInt(0); b.putInt(0)                    // PT_LOAD, offset, vaddr, paddr
    b.putInt(0x1000); b.putInt(0x1000); b.putInt(5); b.putInt(align.toInt())
    return b.array()
}
