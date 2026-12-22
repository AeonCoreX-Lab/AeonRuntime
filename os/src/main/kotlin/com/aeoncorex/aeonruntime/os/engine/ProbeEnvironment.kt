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

/**
 * The device facts engine probes need, behind an interface so probes can be unit-tested without Android.
 * The Android implementation is [AndroidProbeEnvironment].
 */
interface ProbeEnvironment {
    /** ABIs the device supports, most preferred first (e.g. `arm64-v8a`). */
    val supportedAbis: List<String>

    /** Memory page size in bytes (4096 or 16384 on current devices). */
    val pageSizeBytes: Int

    /** Directory Android extracts the app's native libraries into; the only place executables may run from. */
    val nativeLibraryDir: File

    /** The app's private files directory. */
    val filesDir: File

    /** Total device RAM in bytes. */
    val totalMemoryBytes: Long

    /** Free bytes available to this app on the volume holding [dir]. */
    fun freeStorageBytes(dir: File): Long

    /** Text of a file such as `/proc/mounts`, or null if it cannot be read. */
    fun readTextOrNull(path: String): String?

    /** True if this app can really create files in [dir]. */
    fun canWriteDirectory(dir: File): Boolean

    /** Whether root access (su) is available and granted. May block; call off the main thread. */
    suspend fun isRootAvailable(): Boolean
}

/** What a probe is given: the device facts plus the (already computed) root state. */
class ProbeContext(val env: ProbeEnvironment, val rootAvailable: Boolean)

/** One engine's readiness check. Implementations must not start the engine. */
interface EngineProbe {
    val kind: EngineKind
    suspend fun probe(ctx: ProbeContext): EngineAvailability
}
