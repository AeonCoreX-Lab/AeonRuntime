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
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What a probe needs to know about an executable, read from its ELF headers.
 *
 * Two real failure modes motivate this: an executable built for the wrong CPU, and one whose segments are
 * aligned for 4 KB pages being run on a device with 16 KB pages, which fails with "Exec format error".
 */
data class ElfInfo(
    val is64Bit: Boolean,
    val machine: Int,
    val type: Int,
    /** The dynamic linker path (`PT_INTERP`), or null for a statically linked file. */
    val interpreter: String?,
    /** `p_align` of every `PT_LOAD` segment. */
    val loadAlignments: List<Long>,
) {
    val isAarch64: Boolean get() = is64Bit && machine == EM_AARCH64
    val isX86_64: Boolean get() = is64Bit && machine == EM_X86_64
    val isArm32: Boolean get() = !is64Bit && machine == EM_ARM

    /** An executable or position-independent executable (not a plain relocatable or core file). */
    val isExecutable: Boolean get() = type == ET_EXEC || type == ET_DYN

    /** True if every loadable segment is aligned to a multiple of [pageSizeBytes]. */
    fun supportsPageSize(pageSizeBytes: Int): Boolean =
        loadAlignments.isNotEmpty() && loadAlignments.all { it % pageSizeBytes == 0L }

    /** Whether this file can run on a device whose primary ABI is [abi]. */
    fun matchesAbi(abi: String): Boolean = when (abi) {
        "arm64-v8a" -> isAarch64
        "x86_64" -> isX86_64
        "armeabi-v7a" -> isArm32
        else -> false
    }

    companion object {
        const val ET_EXEC = 2
        const val ET_DYN = 3
        const val EM_ARM = 40
        const val EM_X86_64 = 62
        const val EM_AARCH64 = 183
    }
}

/** Minimal, dependency-free ELF header reader (little-endian ELF32 and ELF64, as used on Android). */
object ElfInspector {
    private const val PT_LOAD = 1
    private const val PT_INTERP = 3
    private const val MAX_PROGRAM_HEADERS = 256
    private const val MAX_INTERP_BYTES = 4096

    /** Reads [file]'s ELF headers, or returns null if it is not a readable little-endian ELF file. */
    fun inspect(file: File): ElfInfo? = try {
        RandomAccessFile(file, "r").use { raf -> inspect(RafSource(raf)) }
    } catch (_: java.io.IOException) {
        null
    }

    /** Reads ELF headers from [bytes] (the whole file, or at least its headers). */
    fun inspect(bytes: ByteArray): ElfInfo? = inspect(ArraySource(bytes))

    // ── Source abstraction so the same parser serves files and byte arrays ───────────────────

    private interface Source {
        /** Reads exactly [length] bytes at [offset], or null if out of range. */
        fun read(offset: Long, length: Int): ByteBuffer?
    }

    private class RafSource(private val raf: RandomAccessFile) : Source {
        override fun read(offset: Long, length: Int): ByteBuffer? {
            if (offset < 0 || length < 0 || offset + length > raf.length()) return null
            val buf = ByteArray(length)
            raf.seek(offset)
            raf.readFully(buf)
            return ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        }
    }

    private class ArraySource(private val data: ByteArray) : Source {
        override fun read(offset: Long, length: Int): ByteBuffer? {
            if (offset < 0 || length < 0 || offset + length > data.size) return null
            return ByteBuffer.wrap(data, offset.toInt(), length).slice().order(ByteOrder.LITTLE_ENDIAN)
        }
    }

    private fun inspect(src: Source): ElfInfo? {
        val ident = src.read(0, 20) ?: return null
        if (ident.get(0) != 0x7f.toByte() || ident.get(1) != 'E'.code.toByte() ||
            ident.get(2) != 'L'.code.toByte() || ident.get(3) != 'F'.code.toByte()
        ) return null
        val is64 = when (ident.get(4).toInt()) { 1 -> false; 2 -> true; else -> return null }
        if (ident.get(5).toInt() != 1) return null            // only little-endian
        val type = ident.getShort(16).toInt() and 0xFFFF
        val machine = ident.getShort(18).toInt() and 0xFFFF

        val phoff: Long; val phentsize: Int; val phnum: Int
        if (is64) {
            val h = src.read(32, 28) ?: return null            // e_phoff @32 .. e_phnum @56
            phoff = h.getLong(0)
            phentsize = h.getShort(22).toInt() and 0xFFFF
            phnum = h.getShort(24).toInt() and 0xFFFF
        } else {
            val h = src.read(28, 20) ?: return null            // e_phoff @28 .. e_phnum @44
            phoff = h.getInt(0).toLong() and 0xFFFFFFFFL
            phentsize = h.getShort(14).toInt() and 0xFFFF
            phnum = h.getShort(16).toInt() and 0xFFFF
        }
        if (phnum == 0 || phnum > MAX_PROGRAM_HEADERS) {
            return ElfInfo(is64, machine, type, null, emptyList())
        }
        val minEntry = if (is64) 56 else 32
        if (phentsize < minEntry) return null

        var interpreter: String? = null
        val aligns = ArrayList<Long>()
        for (i in 0 until phnum) {
            val ph = src.read(phoff + i.toLong() * phentsize, minEntry) ?: return null
            val pType = ph.getInt(0)
            val offset: Long; val fileSize: Long; val align: Long
            if (is64) {
                offset = ph.getLong(8); fileSize = ph.getLong(32); align = ph.getLong(48)
            } else {
                offset = ph.getInt(4).toLong() and 0xFFFFFFFFL
                fileSize = ph.getInt(16).toLong() and 0xFFFFFFFFL
                align = ph.getInt(28).toLong() and 0xFFFFFFFFL
            }
            when (pType) {
                PT_LOAD -> aligns += align
                PT_INTERP -> {
                    if (fileSize in 1..MAX_INTERP_BYTES) {
                        val raw = src.read(offset, fileSize.toInt())
                        if (raw != null) {
                            val bytes = ByteArray(fileSize.toInt()); raw.get(bytes)
                            val end = bytes.indexOf(0).let { if (it < 0) bytes.size else it }
                            interpreter = String(bytes, 0, end, Charsets.UTF_8)
                        }
                    }
                }
            }
        }
        return ElfInfo(is64, machine, type, interpreter, aligns)
    }
}
