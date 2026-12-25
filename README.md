# Pakilino Cleaner

A small, privacy-first Android storage utility written in Kotlin.

## Features

- Displays internal storage available, used, and total capacity.
- Clears only Pakilino Cleaner's own cache after confirmation.
- Lets the user grant access to a folder using Android's Storage Access Framework.
- Scans the selected folder off the main thread, with progress text and cancellation.
- Identifies possible temporary files, empty folders, and files at least 100 MB.
- Groups accessible images, videos, and documents in scan results for review.
- Uses bounded traversal (maximum depth, directory count, and result count) to protect device responsiveness.
- Requires manual selection and a second confirmation before deletion.
- Reports successful and failed deletions separately.
- Requires no third-party runtime libraries, accounts, ads, analytics, or network access.

## Safety and Android limitations

- Scan classifications are suggestions. A file extension does not prove that a file is safe to delete.
- Nothing is preselected. Review every item before selecting it for deletion.
- The app does not automatically delete APKs, duplicates, photos, videos, documents, or other personal files.
- The app cannot clear another app's private cache or system files, and does not attempt to bypass Android storage protections.
- No root access or unrestricted all-files permission is requested.
- The scan only sees content exposed by the folder provider and the folder access the user grants. Inaccessible folders are reported; results may be incomplete.
- Large-file detection is based on the file size reported by the selected storage provider.
- Internal storage figures are obtained from Android's data storage volume; they are not a breakdown of every app's storage use.

## Build

Open the project in Android Studio with the Android SDK installed. Build with:

```sh
gradle :app:assembleDebug
```

Minimum Android version: Android 8.0 (API 26).
