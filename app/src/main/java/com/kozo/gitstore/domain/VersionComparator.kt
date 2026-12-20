package com.kozo.gitstore.domain

/**
 * Pure Kotlin version comparison supporting GitHub release tags (e.g., `v1.2.0`,
 * `v0.1.0-beta.1`, `2025.04.1`) and Android `versionCode` comparisons.
 */
object VersionComparator {

    private data class ParsedVersion(
        val coreParts: List<Long>,
        val prereleaseParts: List<String>
    )

    /**
     * Returns > 0 if [versionA] is newer than [versionB], < 0 if older, 0 if equal.
     */
    fun compareVersions(versionA: String, versionB: String): Int {
        val aNorm = normalize(versionA)
        val bNorm = normalize(versionB)
        if (aNorm == bNorm) return 0

        val parsedA = parse(aNorm)
        val parsedB = parse(bNorm)
        if (parsedA == null || parsedB == null) {
            return aNorm.compareTo(bNorm, ignoreCase = true)
        }

        val maxCore = maxOf(parsedA.coreParts.size, parsedB.coreParts.size)
        for (i in 0 until maxCore) {
            val partA = parsedA.coreParts.getOrElse(i) { 0L }
            val partB = parsedB.coreParts.getOrElse(i) { 0L }
            if (partA != partB) return partA.compareTo(partB)
        }

        // Stable release (no prerelease suffix) is newer than a prerelease of the same core version
        val aPre = parsedA.prereleaseParts
        val bPre = parsedB.prereleaseParts
        if (aPre.isEmpty() && bPre.isEmpty()) return 0
        if (aPre.isEmpty()) return 1
        if (bPre.isEmpty()) return -1

        val maxPre = maxOf(aPre.size, bPre.size)
        for (i in 0 until maxPre) {
            if (i >= aPre.size) return -1
            if (i >= bPre.size) return 1
            val segA = aPre[i]
            val segB = bPre[i]
            val numA = segA.toLongOrNull()
            val numB = segB.toLongOrNull()
            val cmp = when {
                numA != null && numB != null -> numA.compareTo(numB)
                numA != null -> -1 // numeric identifiers have lower precedence than non-numeric in SemVer
                numB != null -> 1
                else -> segA.compareTo(segB, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    /**
     * Determines whether the remote release is newer than what is currently installed on device.
     * Priority:
     * 1. Exact `meta.json` versionCode vs device `versionCode` (when both are present).
     * 2. Normalized tag vs `installedVersionName` (live from PackageManager).
     * 3. Normalized tag vs stored `installedTag` (recorded when installed through Kozo Store).
     */
    fun isUpdateAvailable(
        latestTag: String,
        metaVersionCode: Long?,
        metaVersionName: String?,
        deviceVersionCode: Long?,
        deviceVersionName: String?,
        recordedInstalledTag: String?,
        recordedVersionCode: Long?
    ): Boolean {
        if (metaVersionCode != null && deviceVersionCode != null) {
            return metaVersionCode > deviceVersionCode
        }

        val remoteVersionLabel = metaVersionName?.takeIf { it.isNotBlank() } ?: latestTag

        // If the app was installed via Kozo Store and device versionCode hasn't changed since,
        // compare tags directly first.
        if (!recordedInstalledTag.isNullOrBlank() &&
            recordedVersionCode != null &&
            deviceVersionCode == recordedVersionCode
        ) {
            val tagCmp = compareVersions(latestTag, recordedInstalledTag)
            if (tagCmp != 0) return tagCmp > 0
            return false
        }

        if (!deviceVersionName.isNullOrBlank()) {
            return compareVersions(remoteVersionLabel, deviceVersionName) > 0
        }

        if (!recordedInstalledTag.isNullOrBlank()) {
            return compareVersions(latestTag, recordedInstalledTag) > 0
        }

        return false
    }

    fun normalize(raw: String): String {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+") // Strip build metadata per SemVer
            .trim()
    }

    private fun parse(normalized: String): ParsedVersion? {
        if (normalized.isEmpty()) return null
        val dashIndex = normalized.indexOf('-')
        val coreStr = if (dashIndex >= 0) normalized.substring(0, dashIndex) else normalized
        val preStr = if (dashIndex >= 0) normalized.substring(dashIndex + 1) else ""

        val coreParts = coreStr.split('.').mapNotNull { it.toLongOrNull() }
        if (coreParts.isEmpty()) return null

        val prereleaseParts = if (preStr.isBlank()) {
            emptyList()
        } else {
            preStr.split('.', '-', '_').filter { it.isNotBlank() }
        }
        return ParsedVersion(coreParts, prereleaseParts)
    }
}
