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

/** One line of `/proc/mounts`. */
data class MountEntry(
    val device: String,
    val mountPoint: String,
    val fsType: String,
    val options: Set<String>,
) {
    val isReadOnly: Boolean get() = "ro" in options
    val isNoExec: Boolean get() = "noexec" in options
}

object Mounts {
    /** Parses `/proc/mounts` text; malformed lines are skipped. Octal escapes (`\040`) in paths are decoded. */
    fun parse(text: String): List<MountEntry> = text.lineSequence().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 4) null
        else MountEntry(
            device = unescape(parts[0]),
            mountPoint = unescape(parts[1]),
            fsType = parts[2],
            options = parts[3].split(',').toSet(),
        )
    }.toList()

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 3 < s.length && s.substring(i + 1, minOf(i + 4, s.length)).matches(Regex("[0-7]{3}"))) {
                out.append(s.substring(i + 1, i + 4).toInt(8).toChar()); i += 4
            } else { out.append(c); i++ }
        }
        return out.toString()
    }
}

/**
 * Finds a directory this app can write to that lives on a tmpfs.
 *
 * Why: User-Mode Linux keeps guest memory in a file and releases pages with `MADV_REMOVE`, which only a
 * tmpfs supports. Where the app has no writable tmpfs, UML cannot run (the failure is `MADV_REMOVE ... -95`).
 *
 * Assumption to confirm in the Phase 2 device spike: guest memory is mapped executable, so `noexec` mounts
 * are rejected here.
 */
class TmpfsFinder(private val env: ProbeEnvironment) {

    /** A usable location: [directory] is on the tmpfs mounted at [mountPoint]. */
    data class Location(val directory: File, val mountPoint: String)

    fun find(): Location? {
        val mounts = Mounts.parse(env.readTextOrNull("/proc/mounts").orEmpty())
            .filter { it.fsType == "tmpfs" && !it.isReadOnly && !it.isNoExec }
        if (mounts.isEmpty()) return null
        // Prefer the conventional places, then everything else in the order the kernel lists it.
        val preferred = listOf("/dev/shm", "/tmp")
        val ordered = mounts.sortedBy { m -> preferred.indexOf(m.mountPoint).let { if (it < 0) Int.MAX_VALUE else it } }
        for (m in ordered) {
            val dir = File(m.mountPoint)
            if (env.canWriteDirectory(dir)) return Location(dir, m.mountPoint)
        }
        return null
    }
}
