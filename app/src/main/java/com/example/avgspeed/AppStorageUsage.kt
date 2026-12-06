package com.example.avgspeed

import java.io.File

/**
 * Lightweight, read-only accounting of app-private storage.
 *
 * The diagnostics writer is intentionally not allowed to delete or rewrite user data.
 * This helper only measures the files that already exist.
 */
data class AppStorageUsageSnapshot(
    val filesBytes: Long,
    val cacheBytes: Long,
    val codeCacheBytes: Long,
    val diagnosticsBytes: Long,
    val fileCount: Int
) {
    /** Diagnostics is a subset of filesBytes and must not be added a second time. */
    val totalBytes: Long
        get() = safeAdd(safeAdd(filesBytes, cacheBytes), codeCacheBytes)

    companion object {
        private fun safeAdd(first: Long, second: Long): Long =
            if (Long.MAX_VALUE - first < second) Long.MAX_VALUE else first + second
    }
}

object AppStorageUsage {
    fun measure(
        filesDir: File?,
        cacheDir: File?,
        codeCacheDir: File?
    ): AppStorageUsageSnapshot {
        val files = measureDirectory(filesDir)
        val cache = measureDirectory(cacheDir)
        val codeCache = measureDirectory(codeCacheDir)
        val diagnostics = measureDirectory(filesDir?.let { File(it, "diagnostics") })

        return AppStorageUsageSnapshot(
            filesBytes = files.bytes,
            cacheBytes = cache.bytes,
            codeCacheBytes = codeCache.bytes,
            diagnosticsBytes = diagnostics.bytes,
            fileCount = files.fileCount + cache.fileCount + codeCache.fileCount
        )
    }

    private data class DirectoryStats(val bytes: Long, val fileCount: Int)

    private fun measureDirectory(root: File?): DirectoryStats {
        if (root == null || !root.exists()) return DirectoryStats(0L, 0)

        var bytes = 0L
        var count = 0
        val pending = java.util.ArrayDeque<File>()
        val visited = HashSet<String>()
        pending.addLast(root)

        while (pending.isNotEmpty()) {
            val current = pending.removeLast()
            val identity = try {
                current.canonicalPath
            } catch (_: Exception) {
                current.absolutePath
            }
            if (!visited.add(identity)) continue

            when {
                current.isFile -> {
                    val length = current.length().coerceAtLeast(0L)
                    bytes = if (Long.MAX_VALUE - bytes < length) Long.MAX_VALUE else bytes + length
                    if (count < Int.MAX_VALUE) count++
                }
                current.isDirectory -> {
                    val children = try {
                        current.listFiles()
                    } catch (_: SecurityException) {
                        null
                    }
                    children?.forEach { pending.addLast(it) }
                }
            }
        }
        return DirectoryStats(bytes, count)
    }
}
