package com.pakilino.cleaner

import java.io.File

data class CacheClearResult(val bytesBefore: Long, val bytesAfter: Long, val complete: Boolean) {
    val bytesReduced: Long get() = (bytesBefore - bytesAfter).coerceAtLeast(0)
}

/** Operates only inside this application's private cache directory. */
class CacheManager(private val cacheDirectory: File) {
    fun clearOwnCache(): CacheClearResult {
        val before = directorySize(cacheDirectory)
        val deletionComplete = deleteContents(cacheDirectory)
        val after = directorySize(cacheDirectory)
        return CacheClearResult(
            bytesBefore = before.bytes,
            bytesAfter = after.bytes,
            complete = before.complete && deletionComplete && after.complete
        )
    }

    private data class SizeResult(val bytes: Long, val complete: Boolean)

    private fun directorySize(directory: File): SizeResult {
        if (!directory.exists()) return SizeResult(0L, true)
        if (!directory.isDirectory) return SizeResult(0L, false)

        var total = 0L
        var complete = true
        val children = directory.listFiles()
        if (children == null) return SizeResult(0L, false)

        for (file in children) {
            if (file.isDirectory) {
                val nested = directorySize(file)
                total += nested.bytes
                if (!nested.complete) complete = false
            } else if (file.isFile) {
                val length = file.length()
                if (length < 0L) complete = false else total += length
            }
        }
        return SizeResult(total, complete)
    }

    private fun deleteContents(directory: File): Boolean {
        if (!directory.exists()) return true
        if (!directory.isDirectory) return false

        val children = directory.listFiles() ?: return false
        var success = true
        for (file in children) {
            val removed = if (file.isDirectory) {
                deleteContents(file) && file.delete()
            } else {
                file.delete()
            }
            if (!removed && file.exists()) success = false
        }
        return success
    }
}
