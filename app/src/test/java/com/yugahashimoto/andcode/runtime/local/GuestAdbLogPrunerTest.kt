package com.yugahashimoto.andcode.runtime.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

class GuestAdbLogPrunerTest {
    @get:Rule
    val runtime = TemporaryFolder()

    private fun file(
        path: String,
        bytes: Long,
    ): File =
        File(runtime.root, path).apply {
            parentFile?.mkdirs()
            RandomAccessFile(this, "rw").use { it.setLength(bytes) }
        }

    @Test
    fun `large adb logs go from every environment`() {
        val alpine = file("environment/rootfs/tmp/adb.0.log", bytes = 2L * 1024 * 1024)
        val debian = file("environment/antigravity-rootfs/tmp/adb.10234.log", bytes = 2L * 1024 * 1024)

        assertEquals(2, GuestAdbLogPruner.prune(runtime.root))

        assertFalse(alpine.exists())
        assertFalse(debian.exists())
    }

    @Test
    fun `a small log and every other file stay`() {
        val small = file("environment/rootfs/tmp/adb.0.log", bytes = 4096)
        val others =
            listOf("environment/rootfs/tmp/build.log", "environment/rootfs/tmp/my-adb.0.log", "environment/rootfs/root/adb.0.log")
                .map { file(it, bytes = 2L * 1024 * 1024) }

        assertEquals(0, GuestAdbLogPruner.prune(runtime.root))

        assertTrue(small.exists())
        assertTrue(others.all { it.exists() })
    }

    @Test
    fun `a log behind a linked tmp stays`() {
        val elsewhere = file("elsewhere/adb.0.log", bytes = 2L * 1024 * 1024)
        val rootfs = File(runtime.root, "environment/rootfs").apply { mkdirs() }
        Files.createSymbolicLink(File(rootfs, "tmp").toPath(), elsewhere.parentFile.toPath())

        assertEquals(0, GuestAdbLogPruner.prune(runtime.root))

        assertTrue(elsewhere.exists())
    }

    @Test
    fun `a data folder that is reached through a link is cleaned as usual`() {
        val log = file("data/environment/rootfs/tmp/adb.0.log", bytes = 2L * 1024 * 1024)
        val link = File(runtime.root, "link").toPath()
        Files.createSymbolicLink(link, File(runtime.root, "data").toPath())

        assertEquals(1, GuestAdbLogPruner.prune(link.toFile()))

        assertFalse(log.exists())
    }

    @Test
    fun `nothing happens before an environment is installed`() {
        assertEquals(0, GuestAdbLogPruner.prune(runtime.root))
    }
}
