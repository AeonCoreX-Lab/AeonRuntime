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

/** The kinds of Linux execution engine AeonRuntime knows about. */
enum class EngineKind {
    /** User-space path virtualisation with PRoot. No root. Shares the host kernel. */
    PROOT,

    /** A real `chroot` through `su`. Requires root. Shares the host kernel. */
    CHROOT,

    /** User-Mode Linux: a guest kernel running as an ordinary process. No root. */
    UML,

    /** QEMU system emulation. No root when using software emulation (TCG). */
    QEMU,
}
