package com.yugahashimoto.andcode.runtime.local

import java.io.File

/**
 * Deletes adb's own log from the guests' `/tmp` once it has grown large (issue #800).
 *
 * Every adb server that a guest command starts appends to `/tmp/adb.<uid>.log`. adb never rotates that
 * file and nothing else clears the folder, so one phone had collected 74 MB. A small log is kept,
 * because it helps when wireless debugging does not connect.
 */
internal object GuestAdbLogPruner {
    private const val MAX_BYTES = 1024L * 1024
    private val logName = Regex("""adb\.\d+\.log""")

    /**
     * Deletes the large logs of every environment under [runtimeDirectory]; returns how many went. A
     * `/tmp` that is a link, or whose rootfs is one, is left alone: it may lead out of the guest.
     */
    fun prune(runtimeDirectory: File): Int =
        // Resolved first, because Android may reach the app's own data folder through a link.
        File(runtimeDirectory, "environment").canonicalFile.listFiles().orEmpty()
            .map { rootfs -> File(rootfs, "tmp") }
            .filter { it.canonicalFile == it }
            .flatMap { it.listFiles().orEmpty().toList() }
            .count { logName.matches(it.name) && it.isFile && it.length() > MAX_BYTES && it.delete() }
}
