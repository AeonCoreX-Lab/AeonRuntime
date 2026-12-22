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

class TmpfsFinderTest {

    private val androidLikeMounts = """
        rootfs / rootfs ro,seclabel 0 0
        tmpfs /dev tmpfs rw,seclabel,nosuid,relatime,mode=755 0 0
        /dev/block/dm-3 / ext4 ro,seclabel,relatime 0 0
        tmpfs /apex tmpfs rw,seclabel,nosuid,nodev,noexec,relatime,mode=755 0 0
        tmpfs /mnt tmpfs rw,seclabel,nosuid,nodev,noexec,relatime,mode=755 0 0
        /dev/fuse /storage/emulated fuse rw,lazytime 0 0
    """.trimIndent()

    @Test
    fun `parses mount lines and skips malformed ones`() {
        val mounts = Mounts.parse("a /x tmpfs rw,noexec 0 0\nbroken line\n\nb /y ext4 ro 0 0")
        assertEquals(2, mounts.size)
        assertEquals("tmpfs", mounts[0].fsType)
        assertTrue(mounts[0].isNoExec)
        assertFalse(mounts[0].isReadOnly)
        assertTrue(mounts[1].isReadOnly)
    }

    @Test
    fun `decodes octal escapes in mount points`() {
        val mounts = Mounts.parse("tmpfs /mnt/my\\040dir tmpfs rw 0 0")
        assertEquals("/mnt/my dir", mounts.single().mountPoint)
    }

    @Test
    fun `returns null when no tmpfs is writable and executable`() {
        // /dev is writable but is the only tmpfs without noexec; here nothing is writable.
        val env = FakeProbeEnvironment(mountsText = androidLikeMounts, writableDirs = emptySet())
        assertNull(TmpfsFinder(env).find())
    }

    @Test
    fun `ignores noexec tmpfs mounts even when writable`() {
        val env = FakeProbeEnvironment(mountsText = androidLikeMounts, writableDirs = setOf("/apex", "/mnt"))
        assertNull(TmpfsFinder(env).find())
    }

    @Test
    fun `finds a writable executable tmpfs`() {
        val env = FakeProbeEnvironment(mountsText = androidLikeMounts, writableDirs = setOf("/dev"))
        val loc = TmpfsFinder(env).find()
        assertNotNull(loc)
        assertEquals("/dev", loc!!.mountPoint)
    }

    @Test
    fun `prefers dev shm and tmp over other mounts`() {
        val text = "tmpfs /dev tmpfs rw 0 0\ntmpfs /tmp tmpfs rw 0 0\ntmpfs /dev/shm tmpfs rw 0 0"
        val env = FakeProbeEnvironment(mountsText = text, writableDirs = setOf("/dev", "/tmp", "/dev/shm"))
        assertEquals("/dev/shm", TmpfsFinder(env).find()!!.mountPoint)

        val env2 = FakeProbeEnvironment(mountsText = text, writableDirs = setOf("/dev", "/tmp"))
        assertEquals("/tmp", TmpfsFinder(env2).find()!!.mountPoint)
    }

    @Test
    fun `skips read-only tmpfs and non-tmpfs mounts`() {
        val text = "tmpfs /ro tmpfs ro 0 0\next4 /data ext4 rw 0 0"
        val env = FakeProbeEnvironment(mountsText = text, writableDirs = setOf("/ro", "/data"))
        assertNull(TmpfsFinder(env).find())
    }

    @Test
    fun `an unreadable mounts file means no tmpfs`() {
        assertNull(TmpfsFinder(FakeProbeEnvironment(mountsText = null)).find())
    }
}
