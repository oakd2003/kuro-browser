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
    /** PC 版で開くサイト（host の集合）。 */
    val desktopSitesFlow: Flow<Set<String>> = dataStore.data.map { parseSites(it[KEY_DESKTOP_SITES]) }
    /** 住所欄の語を送る検索先（`SearchEngine.id`）。 */
    val searchEngineFlow: Flow<String> =
        dataStore.data.map { it[KEY_SEARCH_ENGINE] ?: SearchEngine.DEFAULT.id }
    /** 完了通知をタップした時、一覧ではなくファイルを直接開くか（既定は開かぬ）。 */
    val notifyOpenFileFlow: Flow<Boolean> =
        dataStore.data.map { it[KEY_NOTIFY_OPEN_FILE] ?: false }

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

    suspend fun setSearchEngine(value: String) {
        dataStore.edit { it[KEY_SEARCH_ENGINE] = value }
    }

    suspend fun setNotifyOpenFile(value: Boolean) {
        dataStore.edit { it[KEY_NOTIFY_OPEN_FILE] = value }
    }

    /** host を PC 版で開くかどうかを覚える。 */
    suspend fun setDesktopSite(host: String, on: Boolean) {
        dataStore.edit { prefs ->
            val now = parseSites(prefs[KEY_DESKTOP_SITES]).toMutableSet()
            if (on) now.add(host) else now.remove(host)
            prefs[KEY_DESKTOP_SITES] = now.joinToString(",")
        }
    }

    suspend fun desktopSites(): Set<String> = parseSites(dataStore.data.first()[KEY_DESKTOP_SITES])

    suspend fun subdir(): String = dataStore.data.first()[KEY_SUBDIR] ?: ""

    suspend fun retentionDays(): Int = dataStore.data.first()[KEY_RETENTION] ?: 7

    suspend fun mainBrowser(): String? = dataStore.data.first()[KEY_MAIN_BROWSER]

    suspend fun ua(): String? = dataStore.data.first()[KEY_UA]

    /** 外から同じリンクを踏んだ時、既に開いているタスクへ移るか（既定は移る）。 */
    suspend fun reuseTask(): Boolean = dataStore.data.first()[KEY_REUSE_TASK] ?: true

    /** 住所欄の語を送る検索先（既定は Google）。 */
    suspend fun searchEngine(): String =
        dataStore.data.first()[KEY_SEARCH_ENGINE] ?: SearchEngine.DEFAULT.id

    /** 完了通知をタップした時、ファイルを直接開くか（既定は開かず一覧へ）。 */
    suspend fun notifyOpenFile(): Boolean =
        dataStore.data.first()[KEY_NOTIFY_OPEN_FILE] ?: false

    companion object {
        private val KEY_SUBDIR = stringPreferencesKey("download_subdir")
        private val KEY_RETENTION = intPreferencesKey("history_retention_days")
        private val KEY_MAIN_BROWSER = stringPreferencesKey("main_browser_package")
        private val KEY_UA = stringPreferencesKey("ua_string")
        private val KEY_REUSE_TASK = booleanPreferencesKey("reuse_task_for_same_url")
        private val KEY_DESKTOP_SITES = stringPreferencesKey("desktop_sites")
        private val KEY_SEARCH_ENGINE = stringPreferencesKey("search_engine")
        private val KEY_NOTIFY_OPEN_FILE = booleanPreferencesKey("notify_open_file")

        private fun parseSites(raw: String?): Set<String> =
            raw.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

        fun get(context: Context): Settings = Settings(context.settingsDataStore)
    }
}
