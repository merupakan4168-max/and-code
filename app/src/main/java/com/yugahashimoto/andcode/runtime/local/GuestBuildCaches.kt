package com.yugahashimoto.andcode.runtime.local

import com.yugahashimoto.andcode.runtime.local.RuntimeCacheGuard.ClearResult
import java.io.File
import java.nio.file.Files
import java.util.UUID

/**
 * The [DISPOSABLE_HOME_CACHES] of the Linux environments: what build tools can download or build
 * again (issue #800). One Android build fills them with more than a gigabyte, and otherwise AndCode
 * only drops them when it rebuilds the environment.
 */
internal object GuestBuildCaches {
    private const val REMOVED = "removed-build-caches"

    /**
     * The cache folders that exist under [runtimeDirectory]. One that is a link, or is reached
     * through one, is left out: the user pointed it at a place of their own.
     */
    fun folders(runtimeDirectory: File): List<File> =
        listOf("rootfs", "antigravity-rootfs")
            .flatMap { rootfs -> DISPOSABLE_HOME_CACHES.map { "environment/$rootfs/$it" } }
            .filter { File(runtimeDirectory, it).canonicalFile == File(runtimeDirectory.canonicalFile, it) }
            .map { File(runtimeDirectory, it) }
            .filter { it.isDirectory }

    /**
     * Deletes the cache folders. Deletes nothing while [isWorking] says that an agent or a build is
     * running, during an install, or while a process has a file in one of them open, as a build in
     * the background and an idle Gradle daemon do.
     *
     * The folders are moved aside first, so a build that starts meanwhile finds no cache instead of
     * half of one. A folder that cannot be moved therefore stays. If the app is stopped before the
     * others are gone, [deleteRemoved] finishes at its next start.
     */
    fun clear(
        runtimeDirectory: File,
        procRoot: File = File("/proc"),
        isWorking: () -> Boolean,
    ): ClearResult {
        val moved =
            RuntimeCacheGuard.whenIdle {
                val folders = folders(runtimeDirectory)
                when {
                    isWorking() -> ClearResult.BUSY
                    isInUse(folders, procRoot) -> ClearResult.IN_USE
                    moveAside(folders, runtimeDirectory) -> ClearResult.CLEARED
                    else -> ClearResult.INCOMPLETE
                }
            } ?: ClearResult.BUSY
        return when (moved) {
            ClearResult.BUSY, ClearResult.IN_USE -> moved
            else -> if (deleteRemoved(runtimeDirectory)) moved else ClearResult.INCOMPLETE
        }
    }

    /** Deletes what [clear] moved aside. Returns true when nothing of it is left. */
    @Synchronized
    fun deleteRemoved(runtimeDirectory: File): Boolean =
        File(runtimeDirectory, "cache").listFiles().orEmpty()
            .filter { it.name.startsWith(REMOVED) }
            .map { deleteTreeWithoutFollowingLinks(it) }
            .all { it }

    private fun moveAside(
        folders: List<File>,
        runtimeDirectory: File,
    ): Boolean {
        // Straight into the download cache, which is there already: a full disk may have no room for a new folder.
        val target = File(runtimeDirectory, "cache").apply { mkdirs() }
        return folders.map { it.renameTo(File(target, "$REMOVED-${UUID.randomUUID()}")) }.all { it }
    }

    /** Whether any process has a file in one of [folders] open. Android shows an app only its own processes. */
    private fun isInUse(
        folders: List<File>,
        procRoot: File,
    ): Boolean {
        val prefixes = folders.map { it.canonicalPath + File.separator }
        return procRoot.listFiles().orEmpty()
            .filter { it.name.all(Char::isDigit) }
            .flatMap { File(it, "fd").listFiles().orEmpty().toList() }
            .mapNotNull { runCatching { Files.readSymbolicLink(it.toPath()).toString() }.getOrNull() }
            .any { open -> prefixes.any(open::startsWith) }
    }
}
