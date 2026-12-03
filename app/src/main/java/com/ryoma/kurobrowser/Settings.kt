package com.ryoma.kurobrowser

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class Settings(private val dataStore: DataStore<Preferences>) {

    val subdirFlow: Flow<String> = dataStore.data.map { it[KEY_SUBDIR] ?: "" }
    val retentionFlow: Flow<Int> = dataStore.data.map { it[KEY_RETENTION] ?: 7 }
    val mainBrowserFlow: Flow<String?> = dataStore.data.map { it[KEY_MAIN_BROWSER] }
    val uaFlow: Flow<String?> = dataStore.data.map { it[KEY_UA] }
    val reuseTaskFlow: Flow<Boolean> = dataStore.data.map { it[KEY_REUSE_TASK] ?: true }

    suspend fun setSubdir(value: String) {
        dataStore.edit { it[KEY_SUBDIR] = value }
    }

    suspend fun setRetention(value: Int) {
        dataStore.edit { it[KEY_RETENTION] = value }
    }

    suspend fun setMainBrowser(value: String?) {
        dataStore.edit {
            if (value == null) it.remove(KEY_MAIN_BROWSER) else it[KEY_MAIN_BROWSER] = value
        }
    }

    suspend fun setUa(value: String?) {
        dataStore.edit {
            if (value == null) it.remove(KEY_UA) else it[KEY_UA] = value
        }
    }

    suspend fun setReuseTask(value: Boolean) {
        dataStore.edit { it[KEY_REUSE_TASK] = value }
    }

    suspend fun subdir(): String = dataStore.data.first()[KEY_SUBDIR] ?: ""

    suspend fun retentionDays(): Int = dataStore.data.first()[KEY_RETENTION] ?: 7

    suspend fun mainBrowser(): String? = dataStore.data.first()[KEY_MAIN_BROWSER]

    suspend fun ua(): String? = dataStore.data.first()[KEY_UA]

    /** 外から同じリンクを踏んだ時、既に開いているタスクへ移るか（既定は移る）。 */
    suspend fun reuseTask(): Boolean = dataStore.data.first()[KEY_REUSE_TASK] ?: true

    companion object {
        private val KEY_SUBDIR = stringPreferencesKey("download_subdir")
        private val KEY_RETENTION = intPreferencesKey("history_retention_days")
        private val KEY_MAIN_BROWSER = stringPreferencesKey("main_browser_package")
        private val KEY_UA = stringPreferencesKey("ua_string")
        private val KEY_REUSE_TASK = booleanPreferencesKey("reuse_task_for_same_url")

        fun get(context: Context): Settings = Settings(context.settingsDataStore)
    }
}
