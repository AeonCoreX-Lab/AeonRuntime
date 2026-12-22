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

/** Where an engine file lives. */
enum class ArtifactLocation {
    /**
     * The app's native library directory. The only place Android lets an app execute files from when
     * targeting a recent SDK, so every executable must be delivered here (packaged as `lib<name>.so`).
     */
    NATIVE_LIBRARY_DIR,

    /** A path under the app's private files directory. Data only: never executed. */
    FILES_DIR,
}

/**
 * One file an engine needs.
 *
 * @property executable true if the file is run as a program (checked: ELF, CPU, page alignment).
 * @property relativePath file name (native library dir) or path relative to `filesDir`.
 */
data class EngineArtifact(
    val relativePath: String,
    val location: ArtifactLocation,
    val executable: Boolean,
    val purpose: String,
) {
    fun resolve(env: ProbeEnvironment): File = when (location) {
        ArtifactLocation.NATIVE_LIBRARY_DIR -> File(env.nativeLibraryDir, relativePath)
        ArtifactLocation.FILES_DIR -> File(env.filesDir, relativePath)
    }
}

/** The files an engine needs. */
data class EngineArtifactSet(val kind: EngineKind, val artifacts: List<EngineArtifact>)

/**
 * PROVISIONAL artifact names. No UML or QEMU binaries are produced yet; the artifact pipeline (Phase 3 of
 * `docs/architecture/vm-engines.md`) owns the final names. Pass a different set to the probes to change them.
 */
object EngineArtifactDefaults {
    val uml = EngineArtifactSet(
        EngineKind.UML,
        listOf(
            EngineArtifact("libaeon_uml.so", ArtifactLocation.NATIVE_LIBRARY_DIR, true, "UML guest kernel (an executable)"),
        ),
    )

    val qemu = EngineArtifactSet(
        EngineKind.QEMU,
        listOf(
            EngineArtifact("libaeon_qemu.so", ArtifactLocation.NATIVE_LIBRARY_DIR, true, "QEMU system emulator (an executable)"),
            EngineArtifact("engines/qemu/Image", ArtifactLocation.FILES_DIR, false, "guest kernel image"),
        ),
    )

    val all: Map<EngineKind, EngineArtifactSet> = mapOf(EngineKind.UML to uml, EngineKind.QEMU to qemu)
}
