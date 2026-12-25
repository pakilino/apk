package com.pakilino.cleaner

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.DocumentsContract
import android.database.Cursor
import android.graphics.Typeface
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var storageText: TextView
    private lateinit var statusText: TextView
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private var selectedTree: Uri? = null
    private val candidates = mutableListOf<Candidate>()
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val cancelScan = AtomicBoolean(false)
    private var scanning = false

    private data class Candidate(
        val uri: Uri,
        val name: String,
        val size: Long,
        val category: String,
        val isDirectory: Boolean = false
    )
    private data class Child(val uri: Uri, val name: String, val size: Long, val isDirectory: Boolean)
    private data class ScanSummary(
        val found: List<Candidate>,
        val directories: Int,
        val files: Int,
        val inaccessible: Int,
        val emptyFolders: Int,
        val largeFiles: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedTree = getPreferences(MODE_PRIVATE).getString(KEY_TREE, null)?.let(Uri::parse)
        buildScreen()
        refreshStorage()
    }

    override fun onDestroy() {
        cancelScan.set(true)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(label("Pakilino Cleaner", 27, true))
        root.addView(label("Private, lightweight storage analysis. You stay in control of every deletion.", 14))
        storageText = label("Checking internal storage…", 16, true)
        storageText.setPadding(0, dp(18), 0, dp(10))
        root.addView(storageText)
        addButton("Refresh storage") { refreshStorage() }
        addButton("Clear this app's cache") { confirmClearOwnCache() }
        root.addView(label("Folder analysis", 19, true).apply { setPadding(0, dp(22), 0, dp(5)) })
        addButton("Choose a folder to analyze") { chooseFolder() }
        addButton("Start smart scan") { startScan() }
        addButton("Cancel scan") { cancelCurrentScan() }
        addButton("Review scan results") { reviewCandidates() }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        root.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(8)
        ).apply { topMargin = dp(12) })
        progressText = label("", 13)
        root.addView(progressText)
        statusText = label(
            if (selectedTree == null) "No folder selected. Choose a folder you want to inspect."
            else "A previously selected folder is available. Start a scan when ready.", 14
        )
        statusText.setPadding(0, dp(12), 0, dp(8))
        root.addView(statusText)
        root.addView(label(
            "Safety: scan results are suggestions, not proof that a file is safe to remove. Nothing is selected automatically. Android does not allow this app to clear other apps' private cache or system files.",
            13
        ).apply { setPadding(0, dp(18), 0, 0) })
    }

    private fun label(text: String, size: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size.toFloat()
            setTextColor(0xFF202124.toInt())
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(5), 0, dp(5))
        }

    private fun addButton(text: String, action: () -> Unit) {
        val button = Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { action() }
        }
        root.addView(button, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })
    }

    private fun refreshStorage() {
        try {
            val stats = StatFs(Environment.getDataDirectory().absolutePath)
            storageText.text = "Internal storage\nAvailable: ${formatBytes(stats.availableBytes)}\nUsed: ${formatBytes((stats.totalBytes - stats.availableBytes).coerceAtLeast(0))}\nTotal: ${formatBytes(stats.totalBytes)}"
        } catch (_: Exception) {
            storageText.text = "Internal storage information is unavailable on this device."
        }
    }

    private fun confirmClearOwnCache() {
        AlertDialog.Builder(this)
            .setTitle("Clear Pakilino Cleaner's cache?")
            .setMessage("Only temporary files belonging to this app will be removed. Other apps are not affected.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ -> clearOwnCache() }
            .show()
    }

    private fun clearOwnCache() {
        val before = directorySize(cacheDir)
        val success = deleteContents(cacheDir)
        val after = directorySize(cacheDir)
        val recovered = (before - after).coerceAtLeast(0)
        statusText.text = if (success) {
            "App cache cleared. Verified cache-size reduction: ${formatBytes(recovered)}."
        } else {
            "Some app-cache files could not be removed. Verified cache-size reduction: ${formatBytes(recovered)}."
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
            statusText.text = "Folder selected. Start a smart scan to inspect accessible contents."
        } catch (_: SecurityException) {
            statusText.text = "Android did not grant lasting access. Please choose the folder again."
        }
    }

    private fun startScan() {
        val tree = selectedTree
        if (tree == null) {
            statusText.text = "Choose a folder first."
            return
        }
        if (scanning) return
        candidates.clear()
        cancelScan.set(false)
        scanning = true
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        progressText.text = "Preparing scan…"
        statusText.text = "Scanning the selected folder. You can cancel at any time."
        worker.execute {
            val found = mutableListOf<Candidate>()
            val queue = ArrayDeque<Pair<Uri, Int>>()
            queue.add(tree to 0)
            var visitedDirs = 0
            var visitedFiles = 0
            var inaccessible = 0
            var emptyFolders = 0
            var largeFiles = 0
            try {
                while (queue.isNotEmpty() && visitedDirs < MAX_DIRECTORIES && found.size < MAX_RESULTS && !cancelScan.get()) {
                    val (directory, depth) = queue.removeFirst()
                    if (depth > MAX_DEPTH) continue
                    visitedDirs++
                    val children = try { queryChildren(directory) } catch (_: Exception) {
                        inaccessible++
                        null
                    }
                    if (children == null) {
                        handler.post { progressText.text = "Folders checked: $visitedDirs · files checked: $visitedFiles" }
                        continue
                    }
                    if (children.isEmpty() && directory != tree) {
                        emptyFolders++
                        found.add(Candidate(directory, "Empty folder", 0L, "Empty folders", true))
                    }
                    for (child in children) {
                        if (cancelScan.get() || found.size >= MAX_RESULTS) break
                        if (child.isDirectory) {
                            queue.add(child.uri to depth + 1)
                        } else {
                            visitedFiles++
                            val category = classify(child.name)
                            if (category != null) found.add(Candidate(child.uri, child.name, child.size, category))
                            if (child.size >= LARGE_FILE_BYTES) {
                                largeFiles++
                                if (category == null) found.add(Candidate(child.uri, child.name, child.size, "Large files"))
                            }
                        }
                    }
                    if (visitedDirs % 5 == 0) {
                        val dirs = visitedDirs
                        val files = visitedFiles
                        handler.post { progressText.text = "Folders checked: $dirs · files checked: $files" }
                    }
                }
            } catch (_: Exception) {
                inaccessible++
            }
            val summary = ScanSummary(found, visitedDirs, visitedFiles, inaccessible, emptyFolders, largeFiles)
            handler.post {
                scanning = false
                candidates.clear()
                candidates.addAll(summary.found)
                progressBar.visibility = View.GONE
                progressText.text = "Scan finished: ${summary.directories} folders · ${summary.files} files checked"
                val stopped = cancelScan.get()
                statusText.text = (if (stopped) "Scan cancelled. " else "Scan complete. ") +
                    "${summary.found.size} review item(s), ${summary.emptyFolders} empty folder(s), " +
                    "${summary.largeFiles} large file(s), ${summary.inaccessible} inaccessible folder(s). " +
                    if (summary.found.size >= MAX_RESULTS || summary.directories >= MAX_DIRECTORIES)
                        "Safety scan limit reached; results may be incomplete." else "Review results before deleting."
            }
        }
    }

    private fun cancelCurrentScan() {
        if (!scanning) {
            statusText.text = "No scan is currently running."
            return
        }
        cancelScan.set(true)
        statusText.text = "Cancelling scan…"
    }

    private fun queryChildren(parent: Uri): List<Child>? {
        val documentId = DocumentsContract.getDocumentId(parent)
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
                val name = cursor.getString(nameCol) ?: "Unnamed item"
                val size = if (cursor.isNull(sizeCol)) 0L else cursor.getLong(sizeCol).coerceAtLeast(0)
                val mime = cursor.getString(mimeCol)
                result.add(Child(
                    DocumentsContract.buildDocumentUriUsingTree(parent, id),
                    name, size, mime == DocumentsContract.Document.MIME_TYPE_DIR
                ))
            }
        } ?: return null
        return result
    }

    private fun classify(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".tmp") || lower.endsWith(".temp") ||
                lower.endsWith(".cache") || lower == "thumbs.db" ||
                lower.endsWith(".bak") || lower.endsWith(".old") -> "Possible temporary files"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
                lower.endsWith(".gif") || lower.endsWith(".webp") || lower.endsWith(".heic") -> "Images"
            lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi") ||
                lower.endsWith(".mov") || lower.endsWith(".webm") -> "Videos"
            lower.endsWith(".pdf") || lower.endsWith(".doc") || lower.endsWith(".docx") ||
                lower.endsWith(".txt") || lower.endsWith(".xls") || lower.endsWith(".xlsx") ||
                lower.endsWith(".ppt") || lower.endsWith(".pptx") -> "Documents"
            else -> null
        }
    }

    private fun reviewCandidates() {
        if (candidates.isEmpty()) {
            statusText.text = "There are no scan results to review."
            return
        }
        val groups = candidates.groupBy { it.category }
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checks = mutableListOf<CheckBox>()
        groups.forEach { (category, items) ->
            container.addView(label("$category · ${items.size}", 16, true))
            items.forEach { item ->
                val check = CheckBox(this).apply {
                    text = if (item.isDirectory) item.name else "${item.name}  (${formatBytes(item.size)})"
                    isChecked = false
                    tag = item
                    setPadding(dp(6), dp(3), dp(6), dp(3))
                }
                checks.add(check)
                container.addView(check)
            }
        }
        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("Review scan results")
            .setMessage("Results are grouped by type. Nothing is preselected. Personal files are shown for analysis only; select only items you intentionally want to remove.")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .setNeutralButton("Select possible junk") { _, _ ->
                checks.filter { (it.tag as? Candidate)?.category == "Possible temporary files" }
                    .forEach { it.isChecked = true }
                showSelectionDialog(checks)
            }
            .setPositiveButton("Continue") { _, _ -> showSelectionDialog(checks) }
            .show()
    }

    private fun showSelectionDialog(checks: List<CheckBox>) {
        val selected = checks.filter { it.isChecked }.mapNotNull { it.tag as? Candidate }
        confirmDeletion(selected)
    }

    private fun confirmDeletion(selected: List<Candidate>) {
        if (selected.isEmpty()) {
            statusText.text = "No items selected. Nothing was deleted."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Confirm deletion")
            .setMessage("Delete ${selected.size} selected item(s) from the folder you chose? This may not be reversible.")
            .setNegativeButton("Keep items", null)
            .setPositiveButton("Delete") { _, _ -> deleteSelected(selected) }
            .show()
    }

    private fun deleteSelected(selected: List<Candidate>) {
        worker.execute {
            var deleted = 0
            var failed = 0
            var bytes = 0L
            selected.forEach { item ->
                try {
                    if (DocumentsContract.deleteDocument(contentResolver, item.uri)) {
                        deleted++
                        bytes += item.size
                    } else failed++
                } catch (_: Exception) {
                    failed++
                }
            }
            handler.post {
                candidates.removeAll(selected.toSet())
                statusText.text = "Deletion report: $deleted removed, $failed not removed. Estimated size represented by successful removals: ${formatBytes(bytes)}."
                refreshStorage()
            }
        }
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
        private const val MAX_DIRECTORIES = 10000
        private const val MAX_DEPTH = 20
        private const val MAX_RESULTS = 2000
        private const val LARGE_FILE_BYTES = 100L * 1024L * 1024L
    }
}
