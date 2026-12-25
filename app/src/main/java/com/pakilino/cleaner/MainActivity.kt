package com.pakilino.cleaner

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private lateinit var storageText: TextView
    private lateinit var statusText: TextView
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private lateinit var engine: StorageEngine
    private var storageRoots: List<Uri> = emptyList()
    private var latestReport: ScanReport? = null
    private var scanRunning = false
    private var scanAfterGrant = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = StorageEngine(contentResolver)
        storageRoots = getPreferences(MODE_PRIVATE)
            .getStringSet(KEY_TREES, mutableSetOf<String>())
            .orEmpty()
            .mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(0xFFF5F7FA.toInt())
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(text("Pakilino Cleaner", 28, true, 0xFF14213D.toInt()))
        root.addView(text("Analyse accessible device storage and review every cleanup before deletion.", 14, false, 0xFF526071.toInt()))

        val storageCard = card()
        storageText = text("Checking storage…", 16, true, 0xFF14213D.toInt())
        storageCard.addView(storageText)
        storageCard.addView(actionButton("Refresh storage") { refreshStorage() })
        root.addView(storageCard)

        root.addView(sectionTitle("Device scan"))
        val scanCard = card()
        scanCard.addView(actionButton("Scan device storage") { startScan() })
        scanCard.addView(actionButton("Optional: add another storage location (SD card)") {
            requestStorageAccess(false)
        })
        scanCard.addView(actionButton("Review installed apps") { showInstalledApps() })
        scanCard.addView(actionButton("Cancel scan") { cancelScan() })
        scanCard.addView(actionButton("Review scan results") { reviewResults() })
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        scanCard.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(8)
        ).apply { topMargin = dp(12) })
        progressText = text("", 12, false, 0xFF526071.toInt())
        scanCard.addView(progressText)
        root.addView(scanCard)

        root.addView(sectionTitle("Scan status"))
        val statusCard = card()
        statusText = text(
            "Automatic shared-storage scan is available. ${storageRoots.size} optional folder location(s) saved.",
            14, false, 0xFF263445.toInt()
        )
        statusCard.addView(statusText)
        root.addView(statusCard)

        root.addView(text(
            "The scan starts without folder selection using Android's shared-storage index. You may optionally add an SD card or extra folder. Android still restricts protected system folders and other apps' private cache directories; inaccessible areas are reported, not counted as clean.",
            12, false, 0xFF526071.toInt()
        ).apply { setPadding(dp(2), dp(14), dp(2), 0) })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setBackgroundColor(0xFFFFFFFF.toInt())
        elevation = dp(2).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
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

    private fun requestStorageAccess(startAfter: Boolean) {
        if (scanRunning) return
        scanAfterGrant = startAfter
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, REQUEST_TREE)
        } catch (_: Exception) {
            statusText.text = "Android could not open the storage-access screen."
        }
    }

    @Deprecated("Uses the platform activity result contract to remain dependency-free")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_TREE || resultCode != RESULT_OK) {
            scanAfterGrant = false
            return
        }
        val uri = data?.data ?: return
        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
            storageRoots = (storageRoots + uri).distinctBy { it.toString() }
            getPreferences(MODE_PRIVATE).edit()
                .putStringSet(KEY_TREES, storageRoots.map { it.toString() }.toSet())
                .apply()
            statusText.text = "Storage location added. ${storageRoots.size} location(s) are available."
            val shouldScan = scanAfterGrant
            scanAfterGrant = false
            if (shouldScan) startScan()
        } catch (_: SecurityException) {
            scanAfterGrant = false
            statusText.text = "Android did not grant persistent storage access. No files were changed."
        }
    }

    private fun startScan(afterPermissionResult: Boolean = false) {
        if (scanRunning) return
        if (!afterPermissionResult && !hasSharedMediaPermission()) {
            val permissions = if (Build.VERSION.SDK_INT >= 34) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            requestPermissions(permissions, REQUEST_MEDIA_PERMISSION)
            statusText.text = "Allow shared-storage access to improve scan coverage. No folder needs to be selected."
            return
        }
         cancelled.set(false)
        scanRunning = true
        latestReport = null
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        progressText.text = "Preparing automatic shared-storage scan…"
        statusText.text = "Scanning accessible shared storage. No folder selection is required."
        val roots = storageRoots
        worker.execute {
            val reports = mutableListOf<ScanReport>()
            try {
                reports.add(engine.scanSharedStorage({ cancelled.get() }) { progress ->
                    handler.post {
                        progressText.text = "Shared storage · Files indexed: ${progress.files}"
                    }
                })
                roots.forEachIndexed { index, tree ->
                    if (cancelled.get()) return@forEachIndexed
                    val report = engine.scan(tree, { cancelled.get() }) { progress ->
                        handler.post {
                            progressText.text = "Optional location ${index + 1}/${roots.size} · Folders: ${progress.directories} · Files: ${progress.files}"
                        }
                    }
                    reports.add(report)
                }
            } catch (error: Exception) {
                handler.post {
                    scanRunning = false
                    progressBar.visibility = View.GONE
                    statusText.text = "Scan could not finish: ${error.message ?: "storage provider error"}"
                }
                return@execute
            }
            val combined = ScanReport(
                entries = reports.flatMap { it.entries }.distinctBy { it.uri.toString() },
                directoriesVisited = reports.sumOf { it.directoriesVisited },
                filesVisited = reports.sumOf { it.filesVisited },
                inaccessibleDirectories = reports.sumOf { it.inaccessibleDirectories },
                emptyDirectories = reports.sumOf { it.emptyDirectories },
                duplicateFiles = reports.sumOf { it.duplicateFiles },
                truncated = reports.any { it.truncated },
                cancelled = cancelled.get() || reports.any { it.cancelled }
            )
            handler.post {
                scanRunning = false
                latestReport = combined
                progressBar.visibility = View.GONE
                progressText.text = "Indexed ${combined.filesVisited} shared-storage files and checked ${combined.directoriesVisited} folders in ${roots.size} optional location(s)."
                val protected = combined.entries.count { it.protectedReason != null }
                val junk = combined.entries.count { it.possibleJunk }
                val trash = combined.entries.count { it.category == "Recycle-bin candidates" }
                statusText.text = buildString {
                    append(if (combined.cancelled) "Scan cancelled. " else "Scan complete. ")
                    append("${combined.entries.size} items found; ${formatBytes(combined.entries.sumOf { it.size })} represented; ")
                    append("$junk possible temporary files; $trash recycle-bin candidates; ")
                    append("$protected protected backup/package items; ${combined.emptyDirectories} empty folders; ")
                    append("${combined.duplicateFiles} duplicate entries; ${combined.inaccessibleDirectories} inaccessible folders.")
                    if (combined.truncated) append(" Scan limits reached; results are incomplete.")
                }
            }
        }
    }


    private fun hasSharedMediaPermission(): Boolean {
        val permissions = if (Build.VERSION.SDK_INT >= 34) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO) else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        return permissions.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    @Deprecated("Uses platform permission callback to remain dependency-free")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MEDIA_PERMISSION) startScan(afterPermissionResult = true)
    }

    private fun showInstalledApps() {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcherIntent, 0)
            .sortedBy { it.loadLabel(packageManager).toString().lowercase(Locale.ROOT) }
        if (apps.isEmpty()) {
            statusText.text = "Android did not expose any launchable apps to this cleaner."
            return
        }
        val labels = apps.map {
            "${it.loadLabel(packageManager)}\nOpen Android settings to review its storage and cache."
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Installed apps visible to Android (${apps.size})")
            .setItems(labels) { _, which ->
                val packageName = apps[which].activityInfo.packageName
                startActivity(Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                ))
            }
            .setNegativeButton("Close", null)
            .show()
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
            compareBy<FileEntry> { it.category }
                .thenByDescending { it.duplicateGroup != null }
                .thenByDescending { it.possibleJunk }
                .thenBy { it.name.lowercase(Locale.ROOT) }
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
                if (entry.possibleJunk) add("possible temporary file")
                if (entry.large) add("large file")
                if (entry.duplicateGroup != null) add("duplicate")
                if (entry.protectedReason != null) add("PROTECTED: ${entry.protectedReason}")
                if (!entry.canDelete) add("deletion unavailable")
            }
            val line = if (entry.isDirectory) entry.name else
                "${entry.name} · ${formatBytes(entry.size)}" +
                    if (annotations.isEmpty()) "" else "\n" + annotations.joinToString(" · ")
            val check = CheckBox(this).apply {
                text = line
                isChecked = false
                isEnabled = entry.canDelete && entry.protectedReason == null
                tag = entry
                setPadding(dp(4), dp(3), dp(4), dp(3))
            }
            checks.add(check)
            container.addView(check)
        }
        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("Review ${sorted.size} scan items")
            .setMessage("Nothing is selected automatically. Backups and application packages are protected. Review every item before selecting it for deletion.")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .setPositiveButton("Continue") { _, _ ->
                val selected = checks.filter { it.isChecked }.mapNotNull { it.tag as? FileEntry }
                confirmDeletion(selected)
            }
            .show()
    }

    private fun confirmDeletion(selected: List<FileEntry>) {
        val safeSelection = selected.filter { it.canDelete && it.protectedReason == null }
        if (safeSelection.isEmpty()) {
            statusText.text = "No eligible items selected. Nothing was deleted."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Confirm deletion")
            .setMessage("Delete ${safeSelection.size} selected item(s)? This may not be reversible. Protected backups and application packages are excluded.")
            .setNegativeButton("Keep items", null)
            .setPositiveButton("Delete") { _, _ -> deleteSelected(safeSelection) }
            .show()
    }

    private fun deleteSelected(selected: List<FileEntry>) {
        worker.execute {
            var deleted = 0
            var failed = 0
            var bytes = 0L
            selected.forEach { entry ->
                try {
                    if (entry.protectedReason == null && engine.delete(entry)) {
                        deleted++
                        bytes += entry.size
                    } else failed++
                } catch (_: Exception) {
                    failed++
                }
            }
            handler.post {
                latestReport = null
                statusText.text = "Cleaning report: $deleted removed, $failed failed. Estimated size represented by successful removals: ${formatBytes(bytes)}."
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
        private const val REQUEST_MEDIA_PERMISSION = 4103
        private const val KEY_TREES = "granted_storage_roots"
    }
}
