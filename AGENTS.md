# AGENTS.md — Kozo Store Project Invariants

This file defines non-negotiable architectural and release invariants for **Kozo Store** (`com.kozo.gitstore`). Every future agent or contributor MUST preserve these rules across all updates.

## 1. Fixed Application Identity
- **`applicationId` MUST remain `com.kozo.gitstore` forever.**
- Never rename `applicationId` or change `namespace` in a way that breaks package identity. Android treats a renamed `applicationId` as a brand-new app, breaking in-place APK upgrades and losing user data.
- Keep `FileProvider` authority anchored to `${applicationId}.fileprovider`.

## 2. Strict Monotonic `versionCode` Increment
- Every release MUST strictly increment the integer `versionCode` in `app/build.gradle.kts` (`newVersionCode > previousVersionCode`).
- `versionCode` starts at `1` for `v0.1.0-beta.1`.
- `versionCode` history: `1 = v0.1.0-beta.1`, `2 = v0.1.0-beta.2`.
- Never reuse or decrease `versionCode`, including on beta/prerelease tags, because Android's `PackageInstaller` rejects downgrades or same-`versionCode` updates when signed with the same key.
- Keep `versionName` aligned with the semantic git tag (without the leading `v`, e.g. `0.1.0-beta.1`).

## 3. Required Android Permissions
`app/src/main/AndroidManifest.xml` MUST retain these permissions (do not remove them without an explicit requirement change):
- `android.permission.INTERNET` — GitHub REST API requests and APK downloads.
- `android.permission.REQUEST_INSTALL_PACKAGES` — Triggering the system package installer for downloaded APKs.
- `android.permission.REQUEST_DELETE_PACKAGES` — `PackageInstaller.uninstall()` for clean reinstall / signature-conflict recovery.
- `android.permission.QUERY_ALL_PACKAGES` — Detecting installed package versions (`PackageManager.getPackageInfo`) and listing installed apps for manual repo-to-package linking on Android 11+.
- `android.permission.POST_NOTIFICATIONS` — Posting background release update notifications on Android 13+ (API 33+); must be checked/requested gracefully at runtime.

## 4. Persistence & Schema Migration Rules
User configuration and local state MUST survive every app upgrade without data loss:
- **DataStore (`settings.preferences_pb`)**:
  - Preference keys (`github_username`, `encrypted_github_pat`, `background_check_enabled`, `background_check_interval_hours`, `last_sync_epoch_ms`, `clean_reinstall_on_update`, `skip_clean_reinstall_confirm`) are **append-only**. Never rename or change the stored type of existing keys without migrating values first.
  - Optional GitHub PAT is stored encrypted using Android Keystore AES-256-GCM (`SecureTokenCipher`). Never log or persist plaintext tokens.
- **Room Database (`StoreDatabase`)**:
  - `exportSchema = true` MUST stay enabled with schemas committed under `app/schemas/`.
  - **Never** use `fallbackToDestructiveMigration()` in production builds.
  - Any modification to `HttpCacheEntity`, `CachedAppEntity`, or `InstalledMappingEntity` MUST increment `StoreDatabase` version and register an explicit `Migration(old, new)` so saved repo-to-package mappings and cached HTTP ETags survive updates.

## 5. R8 / ProGuard Serialization Keep Rules
- Release builds run with `isMinifyEnabled = true` and `isShrinkResources = true`.
- `app/proguard-rules.pro` MUST keep all `kotlinx.serialization` `@Serializable` models, companion `serializer()` methods, and generated `$$serializer` classes under `com.kozo.gitstore.data.remote.model.**` (including GitHub REST API DTOs and optional `meta.json` DTOs) as well as Room entity/database classes.
- Before any release or PR merge, verify **both** `./gradlew test assembleDebug` and `./gradlew assembleRelease` (with R8 enabled) pass with zero warnings/errors.

## 6. GitHub Actions Release Workflow Invariants
- `.github/workflows/release-apk.yml` MUST declare `permissions: contents: write`.
- It MUST trigger on `push: tags: ['v*']` and `workflow_dispatch` (in addition to CI verification on `push`/`pull_request` to `main`).
- It MUST use `softprops/action-gh-release@v3` (never `@v2`).
- Signing secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) are optional: if present, build and upload a signed release APK; if absent, build and upload an installable debug APK with a clear note in the release body.

## 7. Install/Uninstall Safety
- Never run uninstall-first when target package == `context.packageName`.
- Self-update conflicts fall back to exporting to public Downloads.
- Status `PendingIntent`s must be `FLAG_MUTABLE` on API 31+ and target the non-exported `InstallStatusReceiver`.
- Cached APKs are deleted after success, cancel, or failure.
