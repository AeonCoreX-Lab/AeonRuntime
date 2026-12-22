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

/** Shared checks of an engine's files against the device. Returns null when everything passes. */
internal object ArtifactChecks {

    fun firstProblem(env: ProbeEnvironment, set: EngineArtifactSet): EngineAvailability.Unavailable? {
        val primaryAbi = env.supportedAbis.firstOrNull()
        for (a in set.artifacts) {
            val f = a.resolve(env)
            if (!f.isFile) {
                return EngineAvailability.Unavailable(
                    UnavailableReason.ARTIFACT_MISSING,
                    "${a.purpose}: ${f.path} is missing.",
                )
            }
            if (!a.executable) continue

            if (!f.canExecute()) {
                return EngineAvailability.Unavailable(
                    UnavailableReason.ARTIFACT_NOT_EXECUTABLE,
                    "${a.purpose}: ${f.path} is not executable. Executables must be packaged as native libraries " +
                        "so Android extracts them into the native library directory.",
                )
            }
            val elf = ElfInspector.inspect(f)
                ?: return EngineAvailability.Unavailable(
                    UnavailableReason.ARTIFACT_INCOMPATIBLE,
                    "${a.purpose}: ${f.path} is not a little-endian ELF file.",
                )
            if (!elf.isExecutable) {
                return EngineAvailability.Unavailable(
                    UnavailableReason.ARTIFACT_INCOMPATIBLE,
                    "${a.purpose}: ${f.path} is an ELF file but not an executable.",
                )
            }
            if (primaryAbi != null && !elf.matchesAbi(primaryAbi)) {
                return EngineAvailability.Unavailable(
                    UnavailableReason.ARTIFACT_INCOMPATIBLE,
                    "${a.purpose}: ${f.path} is not built for this device's ABI ($primaryAbi).",
                )
            }
            if (!elf.supportsPageSize(env.pageSizeBytes)) {
                return EngineAvailability.Unavailable(
                    UnavailableReason.ARTIFACT_INCOMPATIBLE,
                    "${a.purpose}: ${f.path} is not aligned for this device's ${env.pageSizeBytes}-byte pages " +
                        "(segment alignment ${elf.loadAlignments}). Running it would fail with \"Exec format error\". " +
                        "Rebuild it with 16 KB segment alignment.",
                )
            }
        }
        return null
    }
}
