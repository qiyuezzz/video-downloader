package com.example.videodownload.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 设置数据存储，管理保存路径和画质偏好
 */
class SettingsDataStore(private val context: Context) {

    companion object {
        private val SAVE_LOCATION_KEY = stringPreferencesKey("save_location")
        private val PREFERRED_QUALITY_KEY = stringPreferencesKey("preferred_quality")
        private val DOWNLOAD_HISTORY_KEY = stringPreferencesKey("download_history")
        private val ACTIVE_DOWNLOADS_KEY = stringPreferencesKey("active_downloads")
        private val HISTORY_LAYOUT_KEY = intPreferencesKey("history_layout")
        private val HISTORY_SHOW_TITLE_KEY = booleanPreferencesKey("history_show_title")
        private val WIFI_ONLY_DOWNLOAD_KEY = booleanPreferencesKey("wifi_only_download")
        private val THEME_MODE_KEY = stringPreferencesKey("theme_mode")
        private val LAST_UPDATE_CHECK_TIME_KEY = longPreferencesKey("last_update_check_time")
        private val PLAYBACK_POSITIONS_KEY = stringPreferencesKey("playback_positions")
        private val HISTORY_SORT_KEY = intPreferencesKey("history_sort")

        const val QUALITY_BEST = "best"
        const val QUALITY_720P = "720p"
        const val QUALITY_480P = "480p"

        const val HISTORY_LAYOUT_LIST = 0
        const val HISTORY_LAYOUT_GRID = 1
        const val HISTORY_LAYOUT_COMPACT_GRID = 2

        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"

        /** 本地视频排序方式。 */
        const val HISTORY_SORT_TIME = 0
        const val HISTORY_SORT_SIZE = 1
        const val HISTORY_SORT_DURATION = 2
        const val HISTORY_SORT_NAME = 3
    }

    /** 保存目录的 URI 字符串 */
    val saveLocation: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[SAVE_LOCATION_KEY]
    }

    /** 首选画质 */
    val preferredQuality: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[PREFERRED_QUALITY_KEY] ?: QUALITY_BEST
    }

    /** 历史记录 JSON 字符串 */
    val downloadHistory: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[DOWNLOAD_HISTORY_KEY]
    }

    /** 活跃下载任务 JSON 字符串 */
    val activeDownloads: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[ACTIVE_DOWNLOADS_KEY]
    }

    /** 本地视频页布局：列表、双列或三列。 */
    val historyLayout: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[HISTORY_LAYOUT_KEY]?.takeIf { it in HISTORY_LAYOUT_LIST..HISTORY_LAYOUT_COMPACT_GRID }
            ?: HISTORY_LAYOUT_LIST
    }

    /** 本地视频卡片是否显示标题，默认开启。 */
    val historyShowTitle: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[HISTORY_SHOW_TITLE_KEY] ?: true
    }

    /** 是否仅在 WiFi 环境下下载，默认开启。开启后非 WiFi 下载会提示确认。 */
    val wifiOnlyDownload: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[WIFI_ONLY_DOWNLOAD_KEY] ?: true
    }

    /** 应用外观：跟随系统、浅色或深色。 */
    val themeMode: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[THEME_MODE_KEY]?.takeIf {
            it == THEME_SYSTEM || it == THEME_LIGHT || it == THEME_DARK
        } ?: THEME_SYSTEM
    }

    /** 上次检查应用版本更新的时间戳（毫秒）。0 表示从未检查。 */
    val lastUpdateCheckTime: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[LAST_UPDATE_CHECK_TIME_KEY] ?: 0L
    }

    /** 各视频的播放进度 JSON 字符串（fileUri → 毫秒）。 */
    val playbackPositions: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[PLAYBACK_POSITIONS_KEY]
    }

    /** 本地视频排序方式。 */
    val historySort: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[HISTORY_SORT_KEY]?.takeIf { it in HISTORY_SORT_TIME..HISTORY_SORT_NAME }
            ?: HISTORY_SORT_TIME
    }

    /** 更新历史记录 */
    suspend fun saveDownloadHistory(json: String) {
        context.dataStore.edit { prefs ->
            prefs[DOWNLOAD_HISTORY_KEY] = json
        }
    }

    /** 更新活跃下载任务 */
    suspend fun saveActiveDownloads(json: String) {
        context.dataStore.edit { prefs ->
            prefs[ACTIVE_DOWNLOADS_KEY] = json
        }
    }

    /** 更新保存目录 */
    suspend fun setSaveLocation(uri: String) {
        context.dataStore.edit { prefs ->
            prefs[SAVE_LOCATION_KEY] = uri
        }
    }

    /** 更新首选画质 */
    suspend fun setPreferredQuality(quality: String) {
        context.dataStore.edit { prefs ->
            prefs[PREFERRED_QUALITY_KEY] = quality
        }
    }

    suspend fun setHistoryLayout(layout: Int) {
        context.dataStore.edit { prefs ->
            prefs[HISTORY_LAYOUT_KEY] = layout.coerceIn(
                HISTORY_LAYOUT_LIST,
                HISTORY_LAYOUT_COMPACT_GRID,
            )
        }
    }

    suspend fun setHistoryShowTitle(show: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[HISTORY_SHOW_TITLE_KEY] = show
        }
    }

    suspend fun setWifiOnlyDownload(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[WIFI_ONLY_DOWNLOAD_KEY] = enabled
        }
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { prefs ->
            prefs[THEME_MODE_KEY] = mode.takeIf {
                it == THEME_SYSTEM || it == THEME_LIGHT || it == THEME_DARK
            } ?: THEME_SYSTEM
        }
    }

    /** 更新上次检查应用版本更新的时间戳。 */
    suspend fun setLastUpdateCheckTime(timestamp: Long) {
        context.dataStore.edit { prefs ->
            prefs[LAST_UPDATE_CHECK_TIME_KEY] = timestamp
        }
    }

    suspend fun savePlaybackPositions(json: String) {
        context.dataStore.edit { prefs ->
            prefs[PLAYBACK_POSITIONS_KEY] = json
        }
    }

    suspend fun setHistorySort(sort: Int) {
        context.dataStore.edit { prefs ->
            prefs[HISTORY_SORT_KEY] = sort.coerceIn(HISTORY_SORT_TIME, HISTORY_SORT_NAME)
        }
    }
}
