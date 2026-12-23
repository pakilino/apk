# Pakilino Cleaner

A small, privacy-first Android storage utility written in Kotlin.

## Dependencies

The application has **no third-party runtime libraries**. The UI, storage overview, folder picker, scanning, and deletion use Android framework APIs. Kotlin and the Android Gradle build tools are required to compile the APK.

## Current functionality

- Shows available and total device storage using Android's StatFs API.
- Clears only Pakilino Cleaner's own cache after confirmation.
- Lets the user choose a folder through Android's Storage Access Framework.
- Scans the chosen folder for a limited set of possible temporary-file names and extensions.
- Leaves every scan result unselected until the user reviews and selects it.
- Requires a second confirmation before deletion.
- Counts only successful document deletions in the result.

## Safety and platform limits

- No root access, accounts, ads, analytics, network access, or background services.
- Does not access another app's private data or attempt to bypass Android storage protections.
- Does not request unrestricted all-files access.
- APKs, duplicates, large files, and ambiguous residual files are not automatically deleted.
- A file extension is only a clue; users must decide whether a candidate is safe to remove.
- Some storage providers may restrict listing or deletion. Failed operations are reported as failures.

## Build

Open the project in Android Studio with the Android SDK installed. Build with:

```sh
gradle :app:assembleDebug
```

Minimum Android version: Android 8.0 (API 26).
