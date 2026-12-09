# S Appdater

Lightweight native Android APK updater (Kotlin + Jetpack Compose) that tracks third-party apps from **GitHub Releases**, **HTTPS websites / direct `.apk` URLs**, and **public Telegram channels** (`t.me/s/...`), with **Share → S Appdater** ingestion for WhatsApp/Telegram-shared APKs.

## Key Design Choices
- **No PC required & low permission footprint:** Uses only Android's mandatory `REQUEST_INSTALL_PACKAGES` ("Install unknown apps") plus `INTERNET`, `QUERY_ALL_PACKAGES`, and optional `POST_NOTIFICATIONS`. No Root, AccessibilityService, Usage Access, or All Files Access.
- **Minimal storage & zero background lag:** Metadata-only checks via `WorkManager` (12h periodic) and on-open refresh using `ETag` / `Last-Modified`. Downloaded `.apk` files live only inside private `cacheDir/apks/` and are deleted immediately after installation.
- **Security verification:** Verifies `packageName`, strictly newer `versionCode`, and matching APK signing certificate SHA-256 before installing.
- **Batch updates:** Sequential Android `PackageInstaller` queue by default, with optional **Shizuku** (`ParcelFileDescriptor` → `pm install -r -S`) support for silent one-tap updates without root.

## Build & Test
```bash
./gradlew testDebugUnitTest assembleDebug
```
