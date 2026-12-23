# Kozo Store

A personal GitHub APK store built with Kotlin and Jetpack Compose (Material 3).

## Features
- **Onboarding & Persistent Account**: Validates a GitHub username against the GitHub REST API before saving to DataStore. Optional GitHub Personal Access Token (blank by default) encrypted at rest with Android Keystore AES-256-GCM.
- **APK-Only Discovery & ETag Caching**: Paginates `GET /users/{username}/repos?per_page=100`, checks releases, and displays only repositories with at least one `.apk` release asset. Uses per-endpoint HTTP `ETag` (`If-None-Match` / `304 Not Modified`) caching in Room to preserve unauthenticated rate limits and surfaces exact reset times on `403`/`429`.
- **Version Tracking & Background Notifications**: Parses downloaded APKs with `PackageManager.getPackageArchiveInfo()`, checks live installed versions with `PackageManager.getPackageInfo()`, supports optional `meta.json` release assets and manual package linking, and runs periodic `WorkManager` update checks with Android 13+ notification permission support.
- **Download & Install Flow**: Streams APKs to app-private cache storage with live progress and cancel support, handles multi-APK releases (preferring `arm64-v8a` / universal builds), guides users through "Install unknown apps" permission, uses `PackageInstaller` sessions with explicit `BroadcastReceiver` status callbacks, supports clean uninstall-then-reinstall and automatic conflict recovery for mismatched debug signatures, guards against self-uninstalling Kozo Store (offering export to Downloads on conflict), and cleans up temporary cached APKs.

## Building Locally
```bash
# Unit tests and debug APK
./gradlew testDebugUnitTest assembleDebug

# R8 shrinking and release lint verification (no signing keystore required)
./gradlew minifyReleaseWithR8 lintVitalRelease

# Signed release APK (requires KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
# in environment variables or untracked local.properties — no debug fallback)
./gradlew assembleRelease
```

See [AGENTS.md](AGENTS.md) for application identity, `versionCode`, release signing, `meta.json`, persistence migration, and R8 invariants.
