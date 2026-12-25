package com.pakilino.cleaner

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var storageText: TextView
    private lateinit var statusText: TextView
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private lateinit var engine: StorageEngine
    private lateinit var cacheManager: CacheManager
    private var selectedTree: Uri? = null
    private var latestReport: ScanReport? = null
    private var scanRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = StorageEngine(contentResolver)
        cacheManager = CacheManager(cacheDir)
        selectedTree = getPreferences(MODE_PRIVATE).getString(KEY_TREE, null)?.let(Uri::parse)
        buildScreen()
        refreshStorage()
    }

    override fun onDestroy() {
        cancelled.set(true)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(0xFFF5F7FA.toInt())
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(text("Pakilino Cleaner", 28, true, 0xFF14213D.toInt()))
        root.addView(text("A lightweight storage analyzer that keeps you in control.", 14, false, 0xFF526071.toInt()))
        val storageCard = card()
        storageText = text("Checking internal storage…", 16, true, 0xFF14213D.toInt())
        storageCard.addView(storageText)
        storageCard.addView(actionButton("Refresh storage") { refreshStorage() })
        root.addView(storageCard)

        root.addView(sectionTitle("Smart cleaner"))
        val cleanCard = card()
        cleanCard.addView(actionButton("Choose a folder") { chooseFolder() })
        cleanCard.addView(actionButton("Scan selected folder") { startScan() })
        cleanCard.addView(actionButton("Cancel scan") { cancelScan() })
        cleanCard.addView(actionButton("Review scan results") { reviewResults() })
        cleanCard.addView(actionButton("Browse selected folder") {
            val tree = selectedTree
            if (tree == null) statusText.text = "Choose a folder first." else browseFolder(tree, "Selected folder")
        })
        cleanCard.addView(actionButton("Clear this app's cache") { confirmClearCache() })
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        cleanCard.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(8)
        ).apply { topMargin = dp(12) })
        progressText = text("", 12, false, 0xFF526071.toInt())
        cleanCard.addView(progressText)
        root.addView(cleanCard)

        root.addView(sectionTitle("Status"))
        val statusCard = card()
        statusText = text(
            if (selectedTree == null) "No folder selected. Choose a folder to begin."
            else "A previously selected folder is available.",
            14, false, 0xFF263445.toInt()
        )
        statusCard.addView(statusText)
        root.addView(statusCard)

        root.addView(text(
            "Privacy and safety: no root access, no unrestricted file permission, no network connection, and no automatic deletion. Android limits access to other apps' private data. Scan results are suggestions and must be reviewed.",
            12, false, 0xFF526071.toInt()
        ).apply { setPadding(dp(2), dp(14), dp(2), 0) })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setBackgroundColor(0xFFFFFFFF.toInt())
        elevation = dp(2).toFloat()
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = dp(10)
        layoutParams = params
    }

    private fun text(value: String, size: Int, bold: Boolean, color: Int): TextView =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(5), 0, dp(5))
        }

    private fun sectionTitle(value: String) = text(value, 18, true, 0xFF14213D.toInt()).apply {
        setPadding(0, dp(20), 0, dp(2))
    }

    private fun actionButton(value: String, action: () -> Unit): Button =
        Button(this).apply {
            text = value
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun refreshStorage() {
        try {
            val snapshot = engine.storageSnapshot()
            storageText.text = "Internal storage volume\nUsed: ${formatBytes(snapshot.used)}\nAvailable: ${formatBytes(snapshot.available)}\nTotal: ${formatBytes(snapshot.total)}"
        } catch (_: Exception) {
            storageText.text = "Internal storage information is unavailable."
        }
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
            latestReport = null
            statusText.text = "Folder selected. Start a scan or browse its contents."
        } catch (_: SecurityException) {
            statusText.text = "Android did not grant persistent access. Please choose the folder again."
        }
    }

    private fun startScan() {
        val tree = selectedTree
        if (tree == null) {
            statusText.text = "Choose a folder first."
            return
        }
        if (scanRunning) return
        cancelled.set(false)
        scanRunning = true
        latestReport = null
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        progressText.text = "Preparing scan…"
        statusText.text = "Scanning accessible folders in the background."
        worker.execute {
            val report = try {
                engine.scan(tree, { cancelled.get() }) { progress ->
                    handler.post {
                        progressText.text = "Folders: ${progress.directories} · Files: ${progress.files}"
                    }
                }
            } catch (error: Exception) {
                handler.post {
                    scanRunning = false
                    progressBar.visibility = View.GONE
                    statusText.text = "Scan could not finish: ${error.message ?: "storage provider error"}"
                }
                return@execute
            }
            handler.post {
                scanRunning = false
                latestReport = report
                progressBar.visibility = View.GONE
                progressText.text = "Checked ${report.directoriesVisited} folders and ${report.filesVisited} files."
                val categorySummary = report.entries.groupBy { it.category }.entries
                    .sortedBy { it.key }
                    .take(6)
                    .joinToString(" · ") { (category, items) -> "$category: ${items.size}" }
                statusText.text = buildString {
                    append(if (report.cancelled) "Scan cancelled. " else "Scan complete. ")
                    append("${report.entries.size} items found; ${report.emptyDirectories} empty folders; ")
                    append("${report.duplicateFiles} duplicate-file entries; ${report.inaccessibleDirectories} inaccessible folders.")
                    if (categorySummary.isNotBlank()) append(" Categories: $categorySummary.")
                    if (report.truncated) append(" Scan limit reached; results may be incomplete.")
                }
            }
        }
    }

    private fun cancelScan() {
        if (!scanRunning) {
            statusText.text = "No scan is currently running."
            return
        }
        cancelled.set(true)
        statusText.text = "Cancelling scan…"
    }

    private fun reviewResults() {
        val report = latestReport
        if (report == null || report.entries.isEmpty()) {
            statusText.text = "No scan results are available to review."
            return
        }
        val sorted = report.entries.sortedWith(
            compareBy<FileEntry> { it.category }.thenByDescending { it.duplicateGroup != null }
                .thenByDescending { it.possibleJunk }.thenBy { it.name.lowercase(Locale.ROOT) }
        )
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checks = mutableListOf<CheckBox>()
        var lastCategory = ""
        sorted.forEach { entry ->
            if (entry.category != lastCategory) {
                container.addView(text(entry.category, 15, true, 0xFF14213D.toInt()))
                lastCategory = entry.category
            }
            val annotations = buildList {
                if (entry.possibleJunk) add("possible temp")
                if (entry.large) add("large")
                if (entry.duplicateGroup != null) add("duplicate")
                if (!entry.canDelete) add("not deletable by provider")
            }
            val line = if (entry.isDirectory) entry.name else
                "${entry.name} · ${formatBytes(entry.size)}" +
                    if (annotations.isEmpty()) "" else "\n" + annotations.joinToString(" · ")
            val check = CheckBox(this).apply {
                text = line
                isChecked = false
                isEnabled = entry.canDelete
                tag = entry
                setPadding(dp(4), dp(3), dp(4), dp(3))
            }
            checks.add(check)
            container.addView(check)
        }
        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("Review ${sorted.size} scan items")
            .setMessage("Nothing is selected automatically. Photos, videos, documents, archives, and other personal files may appear. Select only items you intentionally want to delete.")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .setPositiveButton("Continue") { _, _ ->
                val selected = checks.filter { it.isChecked }.mapNotNull { it.tag as? FileEntry }
                confirmDeletion(selected)
            }
            .show()
    }

    private fun confirmDeletion(selected: List<FileEntry>) {
        if (selected.isEmpty()) {
            statusText.text = "No items selected. Nothing was deleted."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Confirm deletion")
            .setMessage("Delete ${selected.size} selected item(s)? This may not be reversible.")
            .setNegativeButton("Keep items", null)
            .setPositiveButton("Delete") { _, _ -> deleteSelected(selected) }
            .show()
    }

    private fun deleteSelected(selected: List<FileEntry>) {
        worker.execute {
            var deleted = 0
            var failed = 0
            var bytes = 0L
            selected.forEach { entry ->
                try {
                    if (engine.delete(entry)) {
                        deleted++
                        bytes += entry.size
                    } else failed++
                } catch (_: Exception) {
                    failed++
                }
            }
            handler.post {
                latestReport = null
                statusText.text = "Deletion report: $deleted removed, $failed failed. Estimated size represented by successful removals: ${formatBytes(bytes)}."
                refreshStorage()
            }
        }
    }

    private fun browseFolder(folder: Uri, title: String) {
        worker.execute {
            val items = try {
                engine.listChildren(folder).sortedWith(
                    compareBy<FileEntry> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) }
                )
            } catch (error: Exception) {
                handler.post { statusText.text = "Could not open folder: ${error.message ?: "access unavailable"}" }
                return@execute
            }
            handler.post {
                val labels = items.map {
                    (if (it.isDirectory) "[Folder] " else "[File] ") + it.name +
                        if (it.isDirectory) "" else " · ${formatBytes(it.size)}"
                }.toTypedArray()
                val dialog = AlertDialog.Builder(this)
                    .setTitle(title + " · ${items.size} items")
                    .setItems(labels) { _, which ->
                        val chosen = items[which]
                        if (chosen.isDirectory) browseFolder(chosen.uri, chosen.name)
                        else showFileDetails(chosen)
                    }
                    .setNegativeButton("Close", null)
                    .setNeutralButton("Filter / sort", null)
                    .create()
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        val input = EditText(this).apply { hint = "Name contains…" }
                        AlertDialog.Builder(this)
                            .setTitle("Filter folder")
                            .setView(input)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Apply") { _, _ ->
                                val query = input.text.toString()
                                val filtered = items.filter { it.name.contains(query, true) }
                                    .sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
                                showFolderList(filtered, title)
                            }
                            .show()
                    }
                }
                dialog.show()
            }
        }
    }

    private fun showFolderList(items: List<FileEntry>, title: String) {
        val labels = items.map {
            (if (it.isDirectory) "[Folder] " else "[File] ") + it.name +
                if (it.isDirectory) "" else " · ${formatBytes(it.size)}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(title + " · ${items.size} items")
            .setItems(labels) { _, which ->
                val chosen = items[which]
                if (chosen.isDirectory) browseFolder(chosen.uri, chosen.name) else showFileDetails(chosen)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showFileDetails(entry: FileEntry) {
        val message = "Name: ${entry.name}\nType: ${entry.mimeType}\nSize: ${formatBytes(entry.size)}\nDeletion supported: ${if (entry.canDelete) "Yes" else "No"}"
        val builder = AlertDialog.Builder(this)
            .setTitle("File details")
            .setMessage(message)
            .setNegativeButton("Close", null)
        if (entry.canDelete) {
            builder.setPositiveButton("Delete") { _, _ -> confirmDeletion(listOf(entry)) }
        }
        builder.show()
    }

    private fun confirmClearCache() {
        AlertDialog.Builder(this)
            .setTitle("Clear this app's cache?")
            .setMessage("Only temporary files owned by Pakilino Cleaner will be removed. Other apps' data is not affected.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ -> clearOwnCache() }
            .show()
    }

    private fun clearOwnCache() {
        worker.execute {
            val result = cacheManager.clearOwnCache()
            handler.post {
                statusText.text = (if (result.complete) "App cache cleared. " else "Cache clearing or size verification was incomplete. ") +
                    (if (result.complete) "Verified cache-size reduction: " else "Measured cache-size reduction: ") +
                    "${formatBytes(result.bytesReduced)}."
                refreshStorage()
            }
        }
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
    }
}
