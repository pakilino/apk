package com.pakilino.cleaner

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.database.Cursor
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale

data class StorageSnapshot(val total: Long, val available: Long) {
    val used: Long get() = (total - available).coerceAtLeast(0)
}

data class FileEntry(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mimeType: String,
    val category: String,
    val isDirectory: Boolean,
    val canDelete: Boolean,
    val duplicateGroup: String? = null,
    val possibleJunk: Boolean = false,
    val large: Boolean = false,
    val protectedReason: String? = null
)

data class ScanProgress(val directories: Int, val files: Int)

data class ScanReport(
    val entries: List<FileEntry>,
    val directoriesVisited: Int,
    val filesVisited: Int,
    val inaccessibleDirectories: Int,
    val emptyDirectories: Int,
    val duplicateFiles: Int,
    val truncated: Boolean,
    val cancelled: Boolean
)

class StorageEngine(private val resolver: ContentResolver) {
    companion object {
        const val MAX_DIRECTORIES = 6000
        const val MAX_DEPTH = 18
        const val MAX_RESULTS = 1200
        const val LARGE_FILE_BYTES = 100L * 1024L * 1024L
        private const val MAX_HASH_BYTES = 16L * 1024L * 1024L
        private const val MAX_HASH_CANDIDATES = 24
    }

    private data class Node(
        val uri: Uri,
        val depth: Int,
        val name: String,
        val canDelete: Boolean,
        val protectedAncestor: Boolean = false,
        val trashAncestor: Boolean = false
    )

    fun storageSnapshot(): StorageSnapshot {
        val stats = StatFs(Environment.getDataDirectory().absolutePath)
        return StorageSnapshot(stats.totalBytes, stats.availableBytes)
    }

    /**
     * Scans Android's shared-storage MediaStore index without asking the user to
     * choose a folder. Results are read-only here: Android may require a separate
     * system approval before deleting items that this app does not own.
     */
    fun scanSharedStorage(
        isCancelled: () -> Boolean,
        onProgress: (ScanProgress) -> Unit
    ): ScanReport {
        val results = mutableListOf<FileEntry>()
        var files = 0
        var inaccessible = 0
        var truncated = false
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE
        )
        try {
            resolver.query(
                collection, projection, null, null,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                while (cursor.moveToNext()) {
                    if (isCancelled()) break
                    if (results.size >= MAX_RESULTS) {
                        truncated = true
                        break
                    }
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Unnamed item"
                    val size = if (cursor.isNull(sizeCol)) 0L else cursor.getLong(sizeCol).coerceAtLeast(0)
                    val mime = if (cursor.isNull(mimeCol)) "application/octet-stream" else cursor.getString(mimeCol)
                    val protection = protectedFileReason(name)
                    results.add(
                        FileEntry(
                            uri = ContentUris.withAppendedId(collection, id),
                            name = name,
                            size = size,
                            mimeType = mime,
                            category = if (protection != null) "Protected backups and app packages" else categoryFor(name, mime),
                            isDirectory = false,
                            canDelete = false,
                            possibleJunk = looksTemporary(name),
                            large = size >= LARGE_FILE_BYTES,
                            protectedReason = protection
                        )
                    )
                    files++
                    if (files % 100 == 0) onProgress(ScanProgress(0, files))
                }
            } ?: run { inaccessible++ }
        } catch (_: SecurityException) {
            inaccessible++
        } catch (_: Exception) {
            inaccessible++
        }
        onProgress(ScanProgress(0, files))
        return ScanReport(
            entries = results,
            directoriesVisited = 0,
            filesVisited = files,
            inaccessibleDirectories = inaccessible,
            emptyDirectories = 0,
            duplicateFiles = 0,
            truncated = truncated,
            cancelled = isCancelled()
        )
    }

    fun listChildren(parent: Uri): List<FileEntry> {
        val documentId = if (parent.pathSegments.contains("document")) {
            DocumentsContract.getDocumentId(parent)
        } else {
            DocumentsContract.getTreeDocumentId(parent)
        }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parent, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS
        )
        val result = mutableListOf<FileEntry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor: Cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            // COLUMN_SIZE is optional in the Storage Access Framework contract.
            // Providers that omit it must not make an otherwise readable folder fail.
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val flagsCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
            while (cursor.moveToNext()) {
                val id = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: "Unnamed item"
                val size = if (sizeCol < 0 || cursor.isNull(sizeCol)) 0L
                    else cursor.getLong(sizeCol).coerceAtLeast(0)
                val mime = cursor.getString(mimeCol) ?: "application/octet-stream"
                val flags = if (flagsCol >= 0 && !cursor.isNull(flagsCol)) cursor.getInt(flagsCol) else 0
                val directory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                result.add(
                    FileEntry(
                        uri = DocumentsContract.buildDocumentUriUsingTree(parent, id),
                        name = name,
                        size = size,
                        mimeType = mime,
                        category = if (directory) "Folders" else categoryFor(name, mime),
                        isDirectory = directory,
                        canDelete = flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0
                    )
                )
            }
        } ?: throw IllegalStateException("The selected storage provider did not return a folder listing.")
        return result
    }

    fun scan(
        tree: Uri,
        isCancelled: () -> Boolean,
        onProgress: (ScanProgress) -> Unit
    ): ScanReport {
        val results = mutableListOf<FileEntry>()
        val filesForHash = mutableListOf<FileEntry>()
        val queue = ArrayDeque<Node>()
        queue.add(Node(tree, 0, "Storage root", false))
        var dirs = 0
        var files = 0
        var inaccessible = 0
        var emptyDirs = 0
        var truncated = false
        var cancelled = false

        while (queue.isNotEmpty()) {
            if (isCancelled()) {
                cancelled = true
                break
            }
            if (dirs >= MAX_DIRECTORIES || results.size >= MAX_RESULTS) {
                truncated = true
                break
            }
            val node = queue.removeFirst()
            if (node.depth > MAX_DEPTH) {
                truncated = true
                continue
            }
            dirs++
            val children = try {
                listChildren(node.uri)
            } catch (_: Exception) {
                inaccessible++
                onProgress(ScanProgress(dirs, files))
                continue
            }
            if (children.isEmpty() && node.uri != tree) {
                emptyDirs++
                results.add(
                    FileEntry(node.uri, node.name, 0L, DocumentsContract.Document.MIME_TYPE_DIR,
                        "Empty folders", true, node.canDelete && !node.protectedAncestor,
                        protectedReason = if (node.protectedAncestor) "Inside a backup folder" else null)
                )
            }
            for (child in children) {
                if (isCancelled()) {
                    cancelled = true
                    break
                }
                if (child.isDirectory) {
                    queue.add(Node(
                        child.uri, node.depth + 1, child.name, child.canDelete,
                        node.protectedAncestor || isBackupDirectory(child.name),
                        node.trashAncestor || isTrashDirectory(child.name)
                    ))
                } else {
                    files++
                    val protection = if (node.protectedAncestor) "Inside a backup folder"
                        else protectedFileReason(child.name)
                    val entry = child.copy(
                        category = when {
                            protection != null -> "Protected backups and app packages"
                            node.trashAncestor -> "Recycle-bin candidates"
                            else -> child.category
                        },
                        canDelete = child.canDelete && protection == null,
                        protectedReason = protection,
                        possibleJunk = looksTemporary(child.name),
                        large = child.size >= LARGE_FILE_BYTES
                    )
                    if (results.size < MAX_RESULTS) {
                        results.add(entry)
                        if (child.size > 0 && child.size <= MAX_HASH_BYTES) filesForHash.add(entry)
                    } else {
                        truncated = true
                        break
                    }
                }
            }
            onProgress(ScanProgress(dirs, files))
            if (cancelled || truncated) break
        }

        val duplicateGroups = findDuplicates(filesForHash, isCancelled)
        val duplicateIds = duplicateGroups.values.flatten().map { it.uri }.toSet()
        val withDuplicates = results.map { entry ->
            val group = duplicateGroups.entries.firstOrNull { (_, groupItems) ->
                groupItems.any { it.uri == entry.uri }
            }?.key
            if (entry.uri in duplicateIds) entry.copy(duplicateGroup = group) else entry
        }
        val duplicateCount = duplicateGroups.values.sumOf { it.size }
        return ScanReport(
            entries = withDuplicates,
            directoriesVisited = dirs,
            filesVisited = files,
            inaccessibleDirectories = inaccessible,
            emptyDirectories = emptyDirs,
            duplicateFiles = duplicateCount,
            truncated = truncated,
            cancelled = cancelled || isCancelled()
        )
    }

    private fun findDuplicates(
        entries: List<FileEntry>,
        isCancelled: () -> Boolean
    ): Map<String, List<FileEntry>> {
        val groupsBySize = entries.groupBy { it.size }.filterValues { it.size > 1 }
        var hashedCandidates = 0
        val duplicates = linkedMapOf<String, List<FileEntry>>()
        for ((_, sameSize) in groupsBySize) {
            if (isCancelled()) break
            val candidates = sameSize.take((MAX_HASH_CANDIDATES - hashedCandidates).coerceAtLeast(0))
            if (candidates.isEmpty()) break
            hashedCandidates += candidates.size
            val byHash = candidates.mapNotNull { entry ->
                val hash = try { sha256(entry.uri, isCancelled) } catch (_: Exception) { null }
                if (hash == null) null else hash to entry
            }.groupBy({ it.first }, { it.second })
            byHash.filterValues { it.size > 1 }.forEach { (hash, items) ->
                duplicates[hash] = items
            }
        }
        return duplicates
    }

    private fun sha256(uri: Uri, isCancelled: () -> Boolean): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        var bytesRead = 0L
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                if (isCancelled()) return null
                val count = input.read(buffer)
                if (count < 0) break
                bytesRead += count
                if (bytesRead > MAX_HASH_BYTES) return null
                digest.update(buffer, 0, count)
            }
        } ?: return null
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun delete(entry: FileEntry): Boolean {
        if (!entry.canDelete) return false
        return DocumentsContract.deleteDocument(resolver, entry.uri)
    }

    private fun isBackupDirectory(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.contains("backup") || lower == "titaniumbackup" ||
            lower == "swiftbackup" || lower == "smart switch"
    }

    private fun isTrashDirectory(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower in setOf(".trash", "trash", ".trashed", "recycle", "recycle bin", "\$recycle.bin")
    }

    private fun protectedFileReason(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".apk") || lower.endsWith(".apks") ||
                lower.endsWith(".xapk") || lower.endsWith(".aab") ->
                "Application installation package"
            lower.endsWith(".obb") -> "Application expansion data"
            lower.contains("backup") || lower.endsWith(".bak") ||
                lower.endsWith(".backup") || lower.endsWith(".ab") ->
                "Backup file"
            else -> null
        }
    }
    private fun looksTemporary(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".tmp") || lower.endsWith(".temp") ||
            lower.endsWith(".cache") || lower == "thumbs.db"
    }

    private fun categoryFor(name: String, mime: String): String {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            looksTemporary(name) -> "Possible temporary files"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
                lower.endsWith(".gif") || lower.endsWith(".webp") || lower.endsWith(".heic") ||
                mime.startsWith("image/") -> "Images"
            lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi") ||
                lower.endsWith(".mov") || lower.endsWith(".webm") || mime.startsWith("video/") -> "Videos"
            lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".m4a") ||
                lower.endsWith(".ogg") || mime.startsWith("audio/") -> "Audio"
            lower.endsWith(".pdf") || lower.endsWith(".doc") || lower.endsWith(".docx") ||
                lower.endsWith(".txt") || lower.endsWith(".xls") || lower.endsWith(".xlsx") ||
                lower.endsWith(".ppt") || lower.endsWith(".pptx") || mime.startsWith("text/") -> "Documents"
            lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z") ||
                lower.endsWith(".tar") || lower.endsWith(".gz") -> "Archives"
            else -> "Other files"
        }
    }
}
