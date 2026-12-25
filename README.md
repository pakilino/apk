# Pakilino Cleaner

A lightweight, privacy-first Android storage analyser and manual cleanup utility written in Kotlin.

## Device scan

- Scan multiple storage locations that the user has granted through Android's Storage Access Framework.
- The first device scan requests access to a storage root; additional locations, such as a removable SD card, can be granted separately.
- Background scanning includes progress reporting, cancellation, and bounded directory/result limits.
- Reports scanned files and folders, empty folders, inaccessible locations, and whether a scan was truncated.
- Classifies common media, document, archive, temporary-file, large-file, duplicate, and accessible recycle-bin candidates.
- Identifies exact duplicate content with SHA-256 for a bounded set of accessible small files.
- Does not preselect any file for deletion. Every deletion requires review and a separate confirmation.

## Backup and application protection

- Protects APK, APKS, XAPK, AAB, and OBB application packages/data from deletion selection.
- Protects files and folders identified by backup-related names and backup extensions.
- Items in recognised trash/recycle-bin folders are shown as candidates and still require individual review and confirmation.
- The app does not silently delete files, application data, or backups.

## Android platform limitations

This app is not a root/system cleaner and must not claim to scan or clear all Android system caches.

- Android scoped storage and the Storage Access Framework limit access to user-granted locations. Protected Android directories may not be selectable or readable.
- Internal and removable storage must each be granted if Android exposes them separately. An SD card is not assumed to be available.
- Ordinary apps cannot directly inspect or clear other apps' private cache directories or application data. This app therefore does not report those caches as scanned or cleared.
- Android does not provide one universal recycle bin. The scan can identify accessible trash/recycle-bin folders, but cannot empty every app's private trash or Android's protected trash store.
- App installation packages and backup-related files are protected from deletion selection. Filename-based protection is conservative but cannot guarantee that every user backup has an obvious name; review all candidates.
- Cloud and removable-storage providers may expose different metadata or deletion capabilities. Inaccessible items and failed operations are reported rather than counted as successful.
- Internal storage capacity figures describe the data storage volume, not the sum of all app-private storage.

## Privacy and implementation

- Native Kotlin and Android framework APIs.
- Minimum Android version: Android 8.0 (API 26).
- No third-party runtime libraries, accounts, ads, analytics, network calls, or automatic cleanup.
- No root access or unrestricted all-files permission.
- Storage operations run on a background executor.

## Build

Open the project in Android Studio with the Android SDK installed. Build with:

```sh
gradle :app:assembleDebug
```

Minimum Android version: Android 8.0 (API 26).
