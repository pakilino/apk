package com.pakilino.cleaner

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.StatFs
import android.provider.DocumentsContract
import android.net.Uri
import android.database.Cursor
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.ArrayDeque
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var storageText: TextView
    private lateinit var statusText: TextView
    private var selectedTree: Uri? = null
    private val candidates = mutableListOf<Candidate>()

    private data class Candidate(val uri: Uri, val name: String, val size: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedTree = getPreferences(MODE_PRIVATE).getString(KEY_TREE, null)?.let(Uri::parse)
        buildScreen()
        refreshStorage()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(label("Pakilino Cleaner", 26, true))
        root.addView(label("A simple cleaner that uses Android's built-in storage tools.", 15))
        storageText = label("Checking storage…", 16, true)
        storageText.setPadding(0, dp(22), 0, dp(12))
        root.addView(storageText)

        addButton("Refresh storage") { refreshStorage() }
        addButton("Clear this app's cache") {
            AlertDialog.Builder(this)
                .setTitle("Clear app cache?")
                .setMessage("This removes temporary files belonging only to Pakilino Cleaner. It does not clear other apps' data.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> clearOwnCache() }
                .show()
        }
        addButton("Choose a folder to scan") { chooseFolder() }
        addButton("Scan chosen folder") { scanChosenFolder() }
        addButton("Review and delete selected files") { reviewCandidates() }

        statusText = label("No folder selected. Choose a folder you want to inspect.", 14)
        statusText.setPadding(0, dp(18), 0, 0)
        root.addView(statusText)
        root.addView(label(
            "Safety: Android protects other apps' private cache and system files. This app will not bypass those protections. Files found in your chosen folder are never deleted without your selection and confirmation.",
            13
        ).apply { setPadding(0, dp(22), 0, 0) })
    }

    private fun label(text: String, size: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size.toFloat()
            setTextColor(0xFF202124.toInt())
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun addButton(text: String, action: () -> Unit) {
        val button = Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { action() }
        }
        root.addView(button, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
    }

    private fun refreshStorage() {
        try {
            val stats = StatFs(filesDir.absolutePath)
            val total = stats.totalBytes
            val free = stats.availableBytes
            storageText.text = "Device storage\nAvailable: ${formatBytes(free)}\nTotal: ${formatBytes(total)}"
        } catch (_: Exception) {
            storageText.text = "Storage information is unavailable on this device."
        }
    }

    private fun clearOwnCache() {
        val before = directorySize(cacheDir)
        val success = deleteContents(cacheDir)
        val after = directorySize(cacheDir)
        val recovered = (before - after).coerceAtLeast(0)
        statusText.text = if (success) {
            "App cache cleared. Verified space difference: ${formatBytes(recovered)}."
        } else {
            "Some app-cache files could not be removed. Verified space difference: ${formatBytes(recovered)}."
        }
        refreshStorage()
    }

    private fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_TREE)
    }

    @Deprecated("Uses the platform activity result contract to remain dependency-free")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_TREE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
            selectedTree = uri
            getPreferences(MODE_PRIVATE).edit().putString(KEY_TREE, uri.toString()).apply()
            candidates.clear()
            statusText.text = "Folder selected. Scan it to find reviewable temporary files."
        } catch (_: SecurityException) {
            statusText.text = "Android did not grant lasting access to that folder. Please choose it again."
        }
    }

    private fun scanChosenFolder() {
        val tree = selectedTree
        if (tree == null) {
            statusText.text = "Choose a folder first."
            return
        }
        candidates.clear()
        try {
            val queue = ArrayDeque<Pair<Uri, Int>>()
            queue.add(tree to 0)
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_SCAN_ITEMS) {
                val (directory, depth) = queue.removeFirst()
                visited++
                if (depth > MAX_DEPTH) continue
                val children = queryChildren(directory) ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        queue.add(child.uri to depth + 1)
                    } else if (isTemporaryCandidate(child.name)) {
                        candidates.add(Candidate(child.uri, child.name, child.size))
                    }
                }
            }
            statusText.text = "Scan complete. ${candidates.size} possible temporary file(s) found. Review before deleting."
        } catch (_: SecurityException) {
            statusText.text = "Access was revoked. Choose the folder again and retry."
        } catch (_: Exception) {
            statusText.text = "The folder could not be fully scanned. Check access and try again."
        }
    }

    private data class Child(val uri: Uri, val name: String, val size: Long, val isDirectory: Boolean)

    private fun queryChildren(parent: Uri): List<Child>? {
        val documentId = DocumentsContract.getTreeDocumentId(parent)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parent, documentId)
        val result = mutableListOf<Child>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor: Cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: "Unnamed file"
                val size = if (cursor.isNull(sizeCol)) 0L else cursor.getLong(sizeCol).coerceAtLeast(0)
                val mime = cursor.getString(mimeCol)
                val uri = DocumentsContract.buildDocumentUriUsingTree(parent, id)
                result.add(Child(uri, name, size, mime == DocumentsContract.Document.MIME_TYPE_DIR))
            }
        }
        return result
    }

    private fun isTemporaryCandidate(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".tmp") || lower.endsWith(".temp") ||
            lower.endsWith(".cache") || lower == "thumbs.db"
    }

    private fun reviewCandidates() {
        if (candidates.isEmpty()) {
            statusText.text = "There are no scan results to review."
            return
        }
        val checks = candidates.map { candidate ->
            CheckBox(this).apply {
                text = "${candidate.name}  (${formatBytes(candidate.size)})"
                isChecked = false
                tag = candidate
                setPadding(dp(8), dp(5), dp(8), dp(5))
            }
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            checks.forEach { addView(it) }
        }
        val scroll = ScrollView(this).apply { addView(list) }
        AlertDialog.Builder(this)
            .setTitle("Review possible temporary files")
            .setMessage("Nothing is preselected. Only tick files you recognize and want to remove.")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete selected") { _, _ ->
                val selected = checks.filter { it.isChecked }.mapNotNull { it.tag as? Candidate }
                confirmDeletion(selected)
            }
            .show()
    }

    private fun confirmDeletion(selected: List<Candidate>) {
        if (selected.isEmpty()) {
            statusText.text = "No files selected. Nothing was deleted."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Confirm deletion")
            .setMessage("Delete ${selected.size} selected file(s) from the folder you chose? This cannot always be undone.")
            .setNegativeButton("Keep files", null)
            .setPositiveButton("Delete") { _, _ -> deleteSelected(selected) }
            .show()
    }

    private fun deleteSelected(selected: List<Candidate>) {
        var deleted = 0
        var bytes = 0L
        for (candidate in selected) {
            try {
                if (DocumentsContract.deleteDocument(contentResolver, candidate.uri)) {
                    deleted++
                    bytes += candidate.size
                }
            } catch (_: Exception) {
                // A failed or revoked deletion is not counted.
            }
        }
        candidates.removeAll(selected.toSet())
        statusText.text = "Deletion result: $deleted of ${selected.size} file(s) removed. Estimated bytes represented by successful removals: ${formatBytes(bytes)}."
        refreshStorage()
    }

    private fun directorySize(directory: java.io.File): Long =
        directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun deleteContents(directory: java.io.File): Boolean {
        var success = true
        directory.listFiles()?.forEach { file ->
            val removed = if (file.isDirectory) deleteContents(file) && file.delete() else file.delete()
            if (!removed && file.exists()) success = false
        }
        return success
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        do {
            value /= 1024.0
            unit++
        } while (value >= 1024 && unit < units.lastIndex)
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_TREE = 4102
        private const val KEY_TREE = "selected_tree_uri"
        private const val MAX_SCAN_ITEMS = 10000
        private const val MAX_DEPTH = 20
    }
}
