# Pakilino Cleaner

A lightweight, privacy-first Android storage cleaner built with Kotlin and Jetpack Compose.

## Project status

Phase 1 — Android project foundation.

## Design principles

- No root access, accounts, ads, analytics, or network dependency.
- Only inspect locations the app is authorized to access.
- Never attempt to delete Android-protected files or another app's private data.
- Treat APKs, duplicates, large files, and ambiguous residual files as review-only.
- Require explicit user selection and confirmation before deleting user files.
- Verify deletion results before reporting reclaimed storage.

## Platform

- Kotlin
- Jetpack Compose
- MVVM
- Kotlin Coroutines
- Gradle Kotlin DSL
- Minimum Android API 26 (Android 8.0)

## Build

Open this repository in the latest stable Android Studio and allow Gradle sync. The Android Gradle wrapper will be added with the first verified local Android build environment. Build a debug APK with `gradle :app:assembleDebug` when Gradle and the Android SDK are installed.

## Important Android limitation

Regular Android apps cannot clear other apps' private cache directories or protected system files. This app will provide safe guidance to Android Settings for those operations rather than bypassing platform protections.
