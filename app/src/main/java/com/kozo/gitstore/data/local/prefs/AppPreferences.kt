package com.kozo.gitstore.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings"
)

data class UserSettings(
    val githubUsername: String = "",
    val githubPat: String = "",
    val backgroundCheckEnabled: Boolean = true,
    val backgroundCheckIntervalHours: Long = DEFAULT_CHECK_INTERVAL_HOURS,
    val lastSyncEpochMs: Long = 0L,
    val cleanReinstallOnUpdate: Boolean = false,
    val skipCleanReinstallConfirm: Boolean = false
) {
    val isConfigured: Boolean get() = githubUsername.isNotBlank()
    val hasPat: Boolean get() = githubPat.isNotBlank()

    companion object {
        const val DEFAULT_CHECK_INTERVAL_HOURS = 12L
        val AVAILABLE_INTERVAL_HOURS = listOf(6L, 12L, 24L)
    }
}

class AppPreferences(
    private val context: Context,
    private val tokenCipher: SecureTokenCipher = SecureTokenCipher()
) {
    private object Keys {
        // Append-only keys (per AGENTS.md persistence invariants)
        val GITHUB_USERNAME = stringPreferencesKey("github_username")
        val ENCRYPTED_GITHUB_PAT = stringPreferencesKey("encrypted_github_pat")
        val BACKGROUND_CHECK_ENABLED = booleanPreferencesKey("background_check_enabled")
        val BACKGROUND_CHECK_INTERVAL_HOURS = longPreferencesKey("background_check_interval_hours")
        val LAST_SYNC_EPOCH_MS = longPreferencesKey("last_sync_epoch_ms")
        val CLEAN_REINSTALL_ON_UPDATE = booleanPreferencesKey("clean_reinstall_on_update")
        val SKIP_CLEAN_REINSTALL_CONFIRM = booleanPreferencesKey("skip_clean_reinstall_confirm")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        val encryptedPat = prefs[Keys.ENCRYPTED_GITHUB_PAT].orEmpty()
        UserSettings(
            githubUsername = prefs[Keys.GITHUB_USERNAME].orEmpty(),
            githubPat = tokenCipher.decrypt(encryptedPat),
            backgroundCheckEnabled = prefs[Keys.BACKGROUND_CHECK_ENABLED] ?: true,
            backgroundCheckIntervalHours = prefs[Keys.BACKGROUND_CHECK_INTERVAL_HOURS]
                ?: UserSettings.DEFAULT_CHECK_INTERVAL_HOURS,
            lastSyncEpochMs = prefs[Keys.LAST_SYNC_EPOCH_MS] ?: 0L,
            cleanReinstallOnUpdate = prefs[Keys.CLEAN_REINSTALL_ON_UPDATE] ?: false,
            skipCleanReinstallConfirm = prefs[Keys.SKIP_CLEAN_REINSTALL_CONFIRM] ?: false
        )
    }

    suspend fun getSettings(): UserSettings = settingsFlow.first()

    suspend fun setGitHubUsername(username: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.GITHUB_USERNAME] = username.trim()
        }
    }

    suspend fun setGitHubPat(rawPat: String) {
        val trimmed = rawPat.trim()
        val encrypted = if (trimmed.isEmpty()) "" else tokenCipher.encrypt(trimmed)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.ENCRYPTED_GITHUB_PAT] = encrypted
        }
    }

    suspend fun setBackgroundCheck(enabled: Boolean, intervalHours: Long? = null) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.BACKGROUND_CHECK_ENABLED] = enabled
            if (intervalHours != null) {
                prefs[Keys.BACKGROUND_CHECK_INTERVAL_HOURS] = intervalHours
            }
        }
    }

    suspend fun setLastSyncEpochMs(epochMs: Long) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_EPOCH_MS] = epochMs
        }
    }

    suspend fun setCleanReinstallOnUpdate(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.CLEAN_REINSTALL_ON_UPDATE] = enabled
        }
    }

    suspend fun setSkipCleanReinstallConfirm(skip: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SKIP_CLEAN_REINSTALL_CONFIRM] = skip
        }
    }
}
