# Pakilino Cleaner

A lightweight, privacy-first Android storage utility written in Kotlin.

## Design

- Native Android UI and framework APIs.
- Minimum Android version: Android 8.0 (API 26).
- No third-party runtime libraries, accounts, ads, analytics, network calls, or background services.
- Storage access is granted by the user through Android's Storage Access Framework.
- Scanning and file operations run on a background executor.

## Features

- Internal storage volume overview: used, available, and total capacity.
- Clears only Pakilino Cleaner's own cache after confirmation.
- Persists user-granted access to a selected folder.
- Bounded background scan with cancellation and progress.
- Folder and file counts, empty-folder detection, and inaccessible-folder reporting.
- File categories for images, videos, audio, documents, archives, and other files.
- Possible temporary-file identification based on conservative filename patterns.
- Large-file identification (100 MiB and above).
- Exact duplicate detection using SHA-256 for accessible files up to 16 MiB, with at most 24 candidate files hashed per scan to limit battery and storage I/O.
- Folder browser with name filtering, file metadata, and provider-supported deletion.
- Manual result selection, a separate deletion confirmation, and success/failure reporting.
- Modular storage and cache-management classes, without third-party runtime dependencies.

## Safety and Android limitations

- Scan classifications are suggestions. A filename or extension does not prove that a file is safe to delete.
- Nothing is preselected for deletion. Photos, videos, documents, archives, and duplicate copies require deliberate user selection.
- Duplicate detection identifies byte-identical content only when the storage provider allows reading the files. Hashing is skipped for files larger than 256 MiB.
- Large files are identified, never automatically removed.
- Empty folders are identified, but deletion remains manual and depends on provider support.
- The app clears only its own cache. Android does not permit an ordinary app to silently clear other apps' private caches or data.
- The app does not request root access or unrestricted all-files permission.
- Android restricts which folders can be selected with the Storage Access Framework. For example, Android 11 and later restrict tree-picker access to certain protected locations.
- Cloud and removable-storage providers may have different capabilities or report incomplete metadata. Inaccessible items and failed operations are not treated as successful.
- Internal storage figures describe the data storage volume; they are not a per-app storage breakdown.

## Build

Open the project in Android Studio with the Android SDK installed. Build with:

\`\`\`sh
gradle :app:assembleDebug
\`\`\`

Minimum Android version: Android 8.0 (API 26).
