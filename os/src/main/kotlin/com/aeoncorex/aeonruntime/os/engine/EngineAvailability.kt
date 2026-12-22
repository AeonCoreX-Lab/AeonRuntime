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

/** Why an engine cannot be used on this device right now. */
enum class UnavailableReason {
    UNSUPPORTED_ARCHITECTURE,
    ROOT_REQUIRED,
    ARTIFACT_MISSING,
    ARTIFACT_NOT_EXECUTABLE,

    /** The file exists but cannot run here, e.g. wrong CPU or not aligned for this device's page size. */
    ARTIFACT_INCOMPATIBLE,

    /** UML keeps guest memory in a file and needs a writable tmpfs for it. */
    NO_WRITABLE_TMPFS,
    INSUFFICIENT_MEMORY,
    INSUFFICIENT_STORAGE,

    /** A probe threw instead of returning a verdict. */
    PROBE_FAILED,
}

/**
 * The verdict of one engine probe.
 *
 * "Available" is deliberately strong: it means the engine has been shown to work, not just that its
 * files are present. A probe that has only checked prerequisites returns [Unproven].
 */
sealed interface EngineAvailability {
    /** Shown to work on this device. */
    data class Available(val notes: List<String> = emptyList()) : EngineAvailability

    /** Prerequisites look satisfied but nothing has proven the engine boots or runs. */
    data class Unproven(val reason: String, val notes: List<String> = emptyList()) : EngineAvailability

    /** Cannot be used here. */
    data class Unavailable(val reason: UnavailableReason, val detail: String) : EngineAvailability

    /** True for [Available] and [Unproven]. */
    val usable: Boolean get() = this !is Unavailable
}
