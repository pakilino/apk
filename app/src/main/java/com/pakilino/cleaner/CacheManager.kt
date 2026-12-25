package com.pakilino.cleaner

import java.io.File

data class CacheClearResult(val bytesBefore: Long, val bytesAfter: Long, val complete: Boolean) {
    val bytesReduced: Long get() = (bytesBefore - bytesAfter).coerceAtLeast(0)
}

/** Operates only inside this application's private cache directory. */
class CacheManager(private val cacheDirectory: File) {
    fun clearOwnCache(): CacheClearResult {
        val before = directorySize(cacheDirectory)
        val complete = deleteContents(cacheDirectory)
        val after = directorySize(cacheDirectory)
        return CacheClearResult(before, after, complete)
    }

    private fun directorySize(directory: File): Long {
        var total = 0L
        directory.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }

    private fun deleteContents(directory: File): Boolean {
        var success = true
        directory.listFiles()?.forEach { file ->
            val removed = if (file.isDirectory) deleteContents(file) && file.delete() else file.delete()
            if (!removed && file.exists()) success = false
        }
        return success
    }
}
