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

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import com.aeoncorex.aeonruntime.os.RootUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** [ProbeEnvironment] backed by the real device. */
class AndroidProbeEnvironment(
    context: Context,
    private val rootCheck: () -> Boolean = { RootUtils.isRooted },
) : ProbeEnvironment {

    private val app: Context = context.applicationContext

    override val supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList()

    override val pageSizeBytes: Int = Os.sysconf(OsConstants._SC_PAGESIZE).toInt()

    override val nativeLibraryDir: File = File(app.applicationInfo.nativeLibraryDir)

    override val filesDir: File = app.filesDir

    override val totalMemoryBytes: Long = run {
        val info = ActivityManager.MemoryInfo()
        (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        info.totalMem
    }

    override fun freeStorageBytes(dir: File): Long = try {
        StatFs(dir.path).availableBytes
    } catch (_: Exception) {
        0L
    }

    // Read through a stream: files under /proc report a length of 0, so File.readText() would be unreliable.
    override fun readTextOrNull(path: String): String? = try {
        File(path).inputStream().bufferedReader().use { it.readText() }
    } catch (_: Exception) {
        null
    }

    // A real write test: permission bits alone say nothing about SELinux or mount options.
    override fun canWriteDirectory(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return try {
            File.createTempFile("aeon-probe", null, dir).delete()
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun isRootAvailable(): Boolean = withContext(Dispatchers.IO) { rootCheck() }
}
