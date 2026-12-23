# AGENTS.md — Kozo Store Project Invariants

This file defines non-negotiable architectural and release invariants for **Kozo Store** (`com.kozo.gitstore`). Every future agent or contributor MUST preserve these rules across all updates.

## 1. Fixed Application Identity
- **`applicationId` MUST remain `com.kozo.gitstore` forever.**
- Never rename `applicationId` or change `namespace` in a way that breaks package identity. Android treats a renamed `applicationId` as a brand-new app, breaking in-place APK upgrades and losing user data.
- Keep `FileProvider` authority anchored to `${applicationId}.fileprovider`.

## 2. Strict Monotonic `versionCode` Increment
- Every release MUST strictly increment the integer `versionCode` in `app/build.gradle.kts` (`newVersionCode > previousVersionCode`).
- `versionCode` starts at `1` for `v0.1.0-beta.1`.
- `versionCode` history: `1 = v0.1.0-beta.1`, `2 = v0.1.0-beta.2`, `3 = v0.1.1-beta.1`.
- Never reuse or decrease `versionCode`, including on beta/prerelease tags, because Android's `PackageInstaller` rejects downgrades or same-`versionCode` updates when signed with the same key.
- Keep `versionName` aligned with the semantic git tag (without the leading `v`, e.g. `0.1.1-beta.1`).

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
- `app/proguard-rules.pro` MUST keep:
  - All `kotlinx.serialization` `@Serializable` models, companion `serializer()` methods, and generated `$$serializer` classes under `com.kozo.gitstore.data.remote.model.**` (including GitHub REST API DTOs and `ReleaseMetaDto` for `meta.json`) and `com.kozo.gitstore.data.local.model.**`.
  - Room `RoomDatabase` subclasses and `@Entity` classes with members.
  - `WorkManager` workers (`com.kozo.gitstore.worker.**` and `CoroutineWorker` constructors).
  - `PackageInstaller` `BroadcastReceiver`s (`InstallStatusReceiver`, `BroadcastReceiver` constructors, and `InstallerOperation`).
  - Encrypted/DataStore GitHub PAT storage classes (`SecureTokenCipher`, `AppPreferences`, `AppPreferences$Keys`, `UserSettings`, and DataStore `GeneratedMessageLite` fields).
- Before any release or PR merge, verify `./gradlew testDebugUnitTest assembleDebug` and `./gradlew minifyReleaseWithR8 lintVitalRelease` (when signing secrets are absent) — and `./gradlew assembleRelease` (with signing credentials configured) — pass with zero errors.

## 6. Release Signing & GitHub Actions Invariants
- Fixed application identity: `applicationId` is `com.kozo.gitstore`. Never generate a new keystore, never commit or attach `*.jks` / `*.keystore` / `local.properties`, and never log secret values.
- **Strict release signing (no debug fallback):**
  - `app/build.gradle.kts` reads `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` strictly from environment variables or an untracked `local.properties` file, binds `buildTypes.release` to `signingConfigs.getByName("release")`, and fails loudly via `verifyReleaseSigningConfig` when any credential or keystore file is missing.
  - Neither local release builds nor CI may fall back to debug signing or unsigned APKs.
- **Workflow (`.github/workflows/release-apk.yml`):**
  - MUST declare `permissions: contents: write`.
  - MUST trigger on `push: tags: ['v*']` and `workflow_dispatch` (in addition to CI verification on `push`/`pull_request` to `main`).
  - MUST use `softprops/action-gh-release@v3` (never `@v2`).
  - MUST validate upfront that all four repository secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) are non-empty and fail immediately if any secret is missing.
  - MUST decode `KEYSTORE_BASE64` to a temporary `.jks` file in `${RUNNER_TEMP}` and delete it in an `if: always()` step.
  - MUST verify the built APK signature via `apksigner verify` (rejecting any `CN=Android Debug` certificate).
- **CI-generated `meta.json` format:**
  - Extracted directly from the built signed APK via `aapt2 dump badging` and attached alongside the signed `.apk` on the GitHub Release:
    ```json
    {
      "packageName": "com.kozo.gitstore",
      "versionCode": 3,
      "versionName": "0.1.1-beta.1"
    }
    ```

## 7. Install/Uninstall Safety
- Never run uninstall-first when target package == `context.packageName`.
- Self-update conflicts fall back to exporting to public Downloads.
- Status `PendingIntent`s must be `FLAG_MUTABLE` on API 31+ and target the non-exported `InstallStatusReceiver`.
- Cached APKs are deleted after success, cancel, or failure.
