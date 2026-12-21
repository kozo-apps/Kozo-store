package com.kozo.gitstore

import android.app.Application
import android.content.Context
import com.kozo.gitstore.data.StoreRepository
import com.kozo.gitstore.data.local.db.StoreDatabase
import com.kozo.gitstore.data.local.prefs.AppPreferences
import com.kozo.gitstore.data.remote.GitHubApiClient
import com.kozo.gitstore.data.remote.RoomHttpCacheStore
import com.kozo.gitstore.system.AndroidPackageInspector
import com.kozo.gitstore.system.ApkDownloader
import com.kozo.gitstore.system.PackageInspector
import com.kozo.gitstore.system.SessionPackageInstaller
import com.kozo.gitstore.worker.UpdateNotificationHelper
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val database: StoreDatabase by lazy { StoreDatabase.create(appContext) }
    val preferences: AppPreferences by lazy { AppPreferences(appContext) }
    val packageInspector: PackageInspector by lazy { AndroidPackageInspector(appContext) }

    val apiClient: GitHubApiClient by lazy {
        GitHubApiClient(
            httpClient = okHttpClient,
            cacheStore = RoomHttpCacheStore(database.storeDao())
        )
    }

    val apkDownloader: ApkDownloader by lazy {
        ApkDownloader(appContext, okHttpClient)
    }

    val sessionInstaller: SessionPackageInstaller by lazy {
        SessionPackageInstaller(appContext)
    }

    val repository: StoreRepository by lazy {
        StoreRepository(
            preferences = preferences,
            dao = database.storeDao(),
            apiClient = apiClient,
            packageInspector = packageInspector
        )
    }
}

class KozoStoreApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        runCatching { container.apkDownloader.cleanupStaleApks() }
        UpdateNotificationHelper.ensureChannel(this)
    }
}
