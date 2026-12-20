package com.kozo.gitstore.domain

import com.kozo.gitstore.data.local.model.StoredApkAsset
import java.util.Locale

/**
 * Selects the best APK asset from a GitHub release containing one or more `.apk` files,
 * preferring `arm64-v8a` / primary device ABI or universal builds.
 */
object ApkAssetSelector {

    fun selectPreferredAsset(
        assets: List<StoredApkAsset>,
        supportedAbis: List<String> = listOf("arm64-v8a", "armeabi-v7a")
    ): StoredApkAsset? {
        if (assets.isEmpty()) return null
        if (assets.size == 1) return assets.first()

        // 1. Prefer device ABIs in priority order (typically arm64-v8a first on modern devices)
        for (abi in supportedAbis) {
            val match = assets.firstOrNull { asset ->
                val lower = asset.name.lowercase(Locale.ROOT)
                lower.contains(abi.lowercase(Locale.ROOT)) ||
                    (abi == "arm64-v8a" && (lower.contains("arm64") || lower.contains("aarch64")))
            }
            if (match != null) return match
        }

        // 2. Prefer universal / fat / release builds without a conflicting ABI marker
        val universalMatch = assets.firstOrNull { asset ->
            val lower = asset.name.lowercase(Locale.ROOT)
            lower.contains("universal") || lower.contains("all-abi") || lower.contains("fat")
        }
        if (universalMatch != null) return universalMatch

        // 3. Prefer non-x86 APK without ABI qualifier (often single universal release APK)
        val neutralMatch = assets.firstOrNull { asset ->
            val lower = asset.name.lowercase(Locale.ROOT)
            !lower.contains("x86") && !lower.contains("armeabi") && !lower.contains("mips")
        }
        return neutralMatch ?: assets.first()
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
