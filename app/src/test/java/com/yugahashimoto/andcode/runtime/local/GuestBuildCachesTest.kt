package com.yugahashimoto.andcode.runtime.local

import com.yugahashimoto.andcode.runtime.local.RuntimeCacheGuard.ClearResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GuestBuildCachesTest {
    @get:Rule
    val runtime = TemporaryFolder()

    /** Stands in for `/proc`, so that the processes of the machine running the tests don't count. */
    @get:Rule
    val proc = TemporaryFolder()

    private fun file(path: String): File =
        File(runtime.root, path).apply {
            parentFile?.mkdirs()
            writeText("x")
        }

    private fun clear(isWorking: Boolean = false) = GuestBuildCaches.clear(runtime.root, proc.root) { isWorking }

    @Test
    fun `clear removes the build caches of both systems`() {
        val caches =
            listOf(
                "$ALPINE/root/.gradle/caches/modules-2/a.jar",
                "$ALPINE/root/.gradle/daemon/8.9/registry.bin",
                "$ALPINE/root/.gradle/wrapper/dists/gradle-8.9-bin/gradle.jar",
                "$ALPINE/root/.npm/_cacache/index-v5/a",
                "$DEBIAN/root/.cache/pip/http/a",
                "$DEBIAN/root/.cache/go-build/00/a",
            ).map(::file)

        assertEquals(ClearResult.CLEARED, clear())

        assertFalse(caches.any { it.exists() })
        assertEquals(emptyList<File>(), GuestBuildCaches.folders(runtime.root))
        assertEquals(0, File(runtime.root, "cache").listFiles()!!.size)
    }

    @Test
    fun `clear keeps sign-ins, chats, projects and installed tools`() {
        file("$ALPINE/root/.gradle/caches/modules-2/a.jar")
        val kept =
            listOf(
                "$ALPINE/root/.gradle/gradle.properties",
                "$ALPINE/root/.gradle/init.d/mirror.gradle",
                "$ALPINE/root/.npm/_npx/1/node_modules/server/index.js",
                "$ALPINE/root/.cache/uv/archive-v0/a",
                "$ALPINE/root/.claude/projects/chat.jsonl",
                "$ALPINE/root/.codex/auth.json",
                "$ALPINE/root/android-sdk/platforms/android-35/android.jar",
                "$DEBIAN/root/.gemini/config/mcp_config.json",
                "workspace/app/.gradle/8.9/checksums/checksums.lock",
                "workspace/app/build/outputs/apk/app.apk",
                "cache/alpine.tar.gz",
            ).map(::file)

        assertEquals(ClearResult.CLEARED, clear())

        assertTrue(kept.all { it.exists() })
    }

    @Test
    fun `clear refuses while an agent or a build is running`() {
        val cached = file("$ALPINE/root/.gradle/caches/modules-2/a.jar")

        assertEquals(ClearResult.BUSY, clear(isWorking = true))

        assertTrue(cached.exists())
    }

    @Test
    fun `clear refuses while an install is running`() =
        runTest {
            val cached = file("$ALPINE/root/.gradle/caches/modules-2/a.jar")

            RuntimeCacheGuard.whileInstalling { assertEquals(ClearResult.BUSY, clear()) }

            assertTrue(cached.exists())
        }

    @Test
    fun `clear refuses while a process has a cached file open`() {
        val cached = file("$ALPINE/root/.gradle/caches/modules-2/a.jar")
        val open = File(proc.root, "4711/fd/12").apply { parentFile?.mkdirs() }
        Files.createSymbolicLink(open.toPath(), cached.canonicalFile.toPath())

        assertEquals(ClearResult.IN_USE, clear())
        assertTrue(cached.exists())

        open.delete()
        Files.createSymbolicLink(open.toPath(), file("workspace/app/notes.txt").canonicalFile.toPath())
        assertEquals(ClearResult.CLEARED, clear())
        assertFalse(cached.exists())
    }

    @Test
    fun `a cache that cannot be moved aside stays whole`() {
        val cached = file("$ALPINE/root/.gradle/caches/modules-2/a.jar")
        // A file in place of the folder they are moved to makes the move fail.
        file("cache")

        assertEquals(ClearResult.INCOMPLETE, clear())

        assertTrue(cached.exists())
    }

    @Test
    fun `what a clear left when the app was stopped goes at the next start`() {
        val left = file("cache/removed-build-caches-0/modules-2/a.jar")
        val kept = listOf("cache/alpine.tar.gz", "$ALPINE/root/.gradle/caches/modules-2/b.jar").map(::file)

        assertTrue(GuestBuildCaches.deleteRemoved(runtime.root))

        assertFalse(left.exists())
        assertTrue(kept.all { it.exists() })
    }

    @Test
    fun `a folder the user linked somewhere else is left alone`() {
        val elsewhere = file("workspace/gradle-home/caches/a.jar")
        File(runtime.root, "$ALPINE/root").mkdirs()
        Files.createSymbolicLink(
            File(runtime.root, "$ALPINE/root/.gradle").toPath(),
            File(runtime.root, "workspace/gradle-home").toPath(),
        )

        assertEquals(emptyList<File>(), GuestBuildCaches.folders(runtime.root))
        assertEquals(ClearResult.CLEARED, clear())

        assertTrue(elsewhere.exists())
    }

    private companion object {
        const val ALPINE = "environment/rootfs"
        const val DEBIAN = "environment/antigravity-rootfs"
    }
}
