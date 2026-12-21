package com.kozo.gitstore.data

import com.kozo.gitstore.data.local.db.CachedAppEntity
import com.kozo.gitstore.data.local.db.InstalledMappingEntity
import com.kozo.gitstore.data.local.db.StoreDao
import com.kozo.gitstore.data.local.model.StoredApkAsset
import com.kozo.gitstore.data.local.prefs.AppPreferences
import com.kozo.gitstore.data.local.prefs.UserSettings
import com.kozo.gitstore.data.remote.ApiResult
import com.kozo.gitstore.data.remote.GitHubApiClient
import com.kozo.gitstore.data.remote.RateLimitInfo
import com.kozo.gitstore.data.remote.model.GitHubUserDto
import com.kozo.gitstore.domain.ApkArchiveInfo
import com.kozo.gitstore.domain.ApkAssetSelector
import com.kozo.gitstore.domain.ApkReleaseFilter
import com.kozo.gitstore.domain.InstallStatus
import com.kozo.gitstore.domain.InstalledPackageInfo
import com.kozo.gitstore.domain.StoreApp
import com.kozo.gitstore.domain.SyncOutcome
import com.kozo.gitstore.domain.VersionComparator
import com.kozo.gitstore.system.PackageInspector
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class StoreRepository(
    private val preferences: AppPreferences,
    private val dao: StoreDao,
    private val apiClient: GitHubApiClient,
    private val packageInspector: PackageInspector,
    private val json: Json = GitHubApiClient.defaultJson()
) {
    private val installedRefreshTick = MutableStateFlow(0L)

    val settingsFlow: Flow<UserSettings> = preferences.settingsFlow

    fun refreshInstalledPackageStates() {
        installedRefreshTick.value = System.currentTimeMillis()
    }

    fun observeStoreApps(): Flow<List<StoreApp>> {
        return combine(
            dao.observeCachedApps(),
            dao.observeInstalledMappings(),
            installedRefreshTick
        ) { cachedApps, mappings, _ ->
            val mappingByRepo = mappings.associateBy { it.repoFullName }
            val abis = packageInspector.supportedAbis()
            cachedApps.mapNotNull { entity ->
                toStoreApp(entity, mappingByRepo[entity.repoFullName], abis)
            }
        }
    }

    suspend fun getCurrentStoreApps(): List<StoreApp> {
        val cachedApps = dao.getCachedApps()
        val mappingByRepo = dao.getInstalledMappings().associateBy { it.repoFullName }
        val abis = packageInspector.supportedAbis()
        return cachedApps.mapNotNull { entity ->
            toStoreApp(entity, mappingByRepo[entity.repoFullName], abis)
        }
    }

    suspend fun validateAndSaveAccount(
        username: String,
        pat: String? = null,
        updatePat: Boolean = false
    ): ApiResult<GitHubUserDto> {
        val cleanUser = username.trim()
        val currentSettings = preferences.getSettings()
        val effectivePat = if (updatePat) pat.orEmpty().trim() else currentSettings.githubPat
        val validation = apiClient.validateUser(cleanUser, effectivePat.ifBlank { null })
        if (validation is ApiResult.Success) {
            val canonicalUsername = validation.data.login
            val userChanged = !currentSettings.githubUsername.equals(canonicalUsername, ignoreCase = true)
            preferences.setGitHubUsername(canonicalUsername)
            if (updatePat) {
                preferences.setGitHubPat(effectivePat)
            }
            if (userChanged) {
                dao.clearCachedApps()
                dao.clearHttpCache()
            }
        }
        return validation
    }

    suspend fun savePat(rawPat: String) {
        preferences.setGitHubPat(rawPat)
    }

    suspend fun updateBackgroundCheck(enabled: Boolean, intervalHours: Long? = null) {
        preferences.setBackgroundCheck(enabled, intervalHours)
    }

    suspend fun setCleanReinstallOnUpdate(enabled: Boolean) {
        preferences.setCleanReinstallOnUpdate(enabled)
    }

    suspend fun setSkipCleanReinstallConfirm(skip: Boolean) {
        preferences.setSkipCleanReinstallConfirm(skip)
    }

    /**
     * Links the repository to the downloaded APK's package name without falsely
     * claiming the new release tag/version is already installed.
     */
    suspend fun linkDownloadedPackage(
        repoFullName: String,
        packageName: String
    ) {
        val existing = dao.getInstalledMapping(repoFullName)
        val samePackage = existing?.packageName == packageName
        dao.upsertInstalledMapping(
            InstalledMappingEntity(
                repoFullName = repoFullName,
                packageName = packageName,
                installedVersionCode = if (samePackage) existing.installedVersionCode else null,
                installedVersionName = if (samePackage) existing.installedVersionName else null,
                installedTag = if (samePackage) existing.installedTag else null,
                linkedManually = false,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        refreshInstalledPackageStates()
    }

    suspend fun recordDownloadedApkMapping(
        repoFullName: String,
        releaseTag: String,
        archiveInfo: ApkArchiveInfo
    ) {
        dao.upsertInstalledMapping(
            InstalledMappingEntity(
                repoFullName = repoFullName,
                packageName = archiveInfo.packageName,
                installedVersionCode = archiveInfo.versionCode,
                installedVersionName = archiveInfo.versionName,
                installedTag = releaseTag,
                linkedManually = false,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        refreshInstalledPackageStates()
    }

    suspend fun linkPackageManually(
        repoFullName: String,
        pkg: InstalledPackageInfo
    ) {
        dao.upsertInstalledMapping(
            InstalledMappingEntity(
                repoFullName = repoFullName,
                packageName = pkg.packageName,
                installedVersionCode = pkg.versionCode,
                installedVersionName = pkg.versionName,
                installedTag = null,
                linkedManually = true,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        refreshInstalledPackageStates()
    }

    suspend fun unlinkPackage(repoFullName: String) {
        dao.deleteInstalledMapping(repoFullName)
        refreshInstalledPackageStates()
    }

    suspend fun syncRepositories(): SyncOutcome {
        val settings = preferences.getSettings()
        val username = settings.githubUsername.trim()
        if (username.isEmpty()) {
            return SyncOutcome.Error("No GitHub username configured.")
        }
        val pat = settings.githubPat.ifBlank { null }

        val reposResult = apiClient.fetchUserRepos(username, pat)
        val repos = when (reposResult) {
            is ApiResult.Success -> reposResult.data
            is ApiResult.RateLimited -> return SyncOutcome.RateLimited(
                resetEpochSeconds = reposResult.resetEpochSeconds,
                message = reposResult.message,
                rateLimit = reposResult.rateLimit
            )
            is ApiResult.NotFound -> return SyncOutcome.Error(reposResult.message)
            is ApiResult.Error -> return SyncOutcome.Error(reposResult.message)
        }

        val activeRepos = repos.filter { !it.disabled }
        val semaphore = Semaphore(MAX_CONCURRENT_RELEASE_REQUESTS)
        val rateLimitedFlag = AtomicBoolean(false)
        val rateLimitHit = AtomicReference<ApiResult.RateLimited?>(null)
        val latestRateLimit = AtomicReference<RateLimitInfo?>(reposResult.rateLimit)
        val allCached304 = AtomicBoolean(reposResult.fromCache304)

        val discoveredApps: List<CachedAppEntity> = coroutineScope {
            activeRepos.map { repo ->
                async {
                    if (rateLimitedFlag.get()) return@async null
                    semaphore.withPermit {
                        if (rateLimitedFlag.get()) return@withPermit null
                        when (val relResult = apiClient.fetchReleases(repo.owner.login, repo.name, pat)) {
                            is ApiResult.Success -> {
                                if (!relResult.fromCache304) allCached304.set(false)
                                relResult.rateLimit?.let { latestRateLimit.set(it) }
                                val latestApkRelease = ApkReleaseFilter.latestApkRelease(relResult.data)
                                    ?: return@withPermit null

                                val apkAssets = ApkReleaseFilter.apkAssets(latestApkRelease)
                                    .map { asset ->
                                        StoredApkAsset(
                                            id = asset.id,
                                            name = asset.name,
                                            downloadUrl = asset.browserDownloadUrl,
                                            sizeBytes = asset.size,
                                            contentType = asset.contentType
                                        )
                                    }

                                val metaAsset = latestApkRelease.assets.firstOrNull {
                                    it.name.equals("meta.json", ignoreCase = true)
                                }
                                val meta = metaAsset?.let {
                                    apiClient.fetchReleaseMeta(it.browserDownloadUrl, pat)
                                }

                                CachedAppEntity(
                                    repoFullName = repo.fullName,
                                    owner = repo.owner.login,
                                    repoName = repo.name,
                                    description = repo.description,
                                    htmlUrl = repo.htmlUrl,
                                    latestTag = latestApkRelease.tagName,
                                    releaseName = latestApkRelease.name,
                                    releaseNotes = latestApkRelease.body,
                                    isPrerelease = latestApkRelease.prerelease,
                                    publishedAt = latestApkRelease.publishedAt ?: latestApkRelease.createdAt,
                                    assetsJson = json.encodeToString(
                                        ListSerializer(StoredApkAsset.serializer()),
                                        apkAssets
                                    ),
                                    metaPackageName = meta?.packageName,
                                    metaVersionCode = meta?.versionCode,
                                    metaVersionName = meta?.versionName,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            }

                            is ApiResult.RateLimited -> {
                                rateLimitedFlag.set(true)
                                rateLimitHit.compareAndSet(null, relResult)
                                null
                            }

                            is ApiResult.NotFound, is ApiResult.Error -> null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (discoveredApps.isNotEmpty()) {
            dao.upsertCachedApps(discoveredApps)
        }

        val hitRateLimit = rateLimitHit.get()
        if (hitRateLimit != null) {
            return SyncOutcome.RateLimited(
                resetEpochSeconds = hitRateLimit.resetEpochSeconds,
                message = hitRateLimit.message,
                rateLimit = hitRateLimit.rateLimit ?: latestRateLimit.get()
            )
        }

        // Only prune stale repos when the full scan succeeded without rate-limit interruption
        if (discoveredApps.isEmpty()) {
            dao.clearCachedApps()
        } else {
            dao.deleteStaleCachedApps(discoveredApps.map { it.repoFullName })
        }

        preferences.setLastSyncEpochMs(System.currentTimeMillis())
        refreshInstalledPackageStates()

        val currentApps = getCurrentStoreApps()
        val updates = currentApps.filter { it.installStatus == InstallStatus.UPDATE_AVAILABLE }
        return SyncOutcome.Success(
            appCount = currentApps.size,
            updatesAvailable = updates,
            rateLimit = latestRateLimit.get(),
            allCached304 = allCached304.get()
        )
    }

    private fun toStoreApp(
        entity: CachedAppEntity,
        mapping: InstalledMappingEntity?,
        supportedAbis: List<String>
    ): StoreApp? {
        val apkAssets = runCatching {
            json.decodeFromString(ListSerializer(StoredApkAsset.serializer()), entity.assetsJson)
        }.getOrDefault(emptyList())
        val primaryAsset = ApkAssetSelector.selectPreferredAsset(apkAssets, supportedAbis)
            ?: return null

        val candidatePackage = mapping?.packageName ?: entity.metaPackageName
        val livePkgInfo = candidatePackage?.let { packageInspector.getInstalledPackageInfo(it) }

        val installStatus = if (livePkgInfo == null) {
            InstallStatus.NOT_INSTALLED
        } else {
            val hasUpdate = VersionComparator.isUpdateAvailable(
                latestTag = entity.latestTag,
                metaVersionCode = entity.metaVersionCode,
                metaVersionName = entity.metaVersionName,
                deviceVersionCode = livePkgInfo.versionCode,
                deviceVersionName = livePkgInfo.versionName,
                recordedInstalledTag = mapping?.installedTag,
                recordedVersionCode = mapping?.installedVersionCode
            )
            if (hasUpdate) InstallStatus.UPDATE_AVAILABLE else InstallStatus.UP_TO_DATE
        }

        return StoreApp(
            repoFullName = entity.repoFullName,
            owner = entity.owner,
            repoName = entity.repoName,
            description = entity.description.orEmpty().ifBlank { "No repository description provided." },
            htmlUrl = entity.htmlUrl,
            latestTag = entity.latestTag,
            releaseName = entity.releaseName.orEmpty().ifBlank { entity.latestTag },
            releaseNotes = entity.releaseNotes.orEmpty(),
            isPrerelease = entity.isPrerelease,
            publishedAt = entity.publishedAt,
            apkAssets = apkAssets,
            primaryAsset = primaryAsset,
            metaPackageName = entity.metaPackageName,
            metaVersionCode = entity.metaVersionCode,
            metaVersionName = entity.metaVersionName,
            mappedPackageName = livePkgInfo?.packageName ?: mapping?.packageName,
            installedVersionCode = livePkgInfo?.versionCode,
            installedVersionName = livePkgInfo?.versionName,
            installedTag = mapping?.installedTag,
            installStatus = installStatus
        )
    }

    companion object {
        private const val MAX_CONCURRENT_RELEASE_REQUESTS = 4
    }
}
