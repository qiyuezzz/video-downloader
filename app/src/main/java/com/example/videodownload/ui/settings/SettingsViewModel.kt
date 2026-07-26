package com.example.videodownload.ui.settings

import android.app.Application
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.videodownload.data.DownloadRecordCodec
import com.example.videodownload.R
import com.example.videodownload.data.SettingsDataStore
import com.example.videodownload.data.model.DownloadHistoryItem
import com.example.videodownload.parser.YtDlpEngine
import com.example.videodownload.util.detailedMessage
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * yt-dlp 更新状态
 */
sealed class UpdateState {
    data object Idle : UpdateState()
    data object Updating : UpdateState()
    data class Success(val version: String) : UpdateState()
    data class Error(val message: String) : UpdateState()
}

sealed class HistoryRestoreState {
    data object Idle : HistoryRestoreState()
    data object Scanning : HistoryRestoreState()
    data class Success(val restoredCount: Int) : HistoryRestoreState()
    data class Error(val message: String) : HistoryRestoreState()
}

/**
 * 设置页 ViewModel
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsDataStore = SettingsDataStore(application)

    val saveLocation = settingsDataStore.saveLocation
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val saveLocationName = settingsDataStore.saveLocation
        .map { uri ->
            if (uri == null) return@map null
            withContext(Dispatchers.IO) {
                DocumentFile.fromTreeUri(getApplication(), uri.toUri())?.name
                    ?: uri.toUri().lastPathSegment
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val preferredQuality = settingsDataStore.preferredQuality
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsDataStore.QUALITY_BEST)

    val themeMode = settingsDataStore.themeMode.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        SettingsDataStore.THEME_SYSTEM,
    )

    val wifiOnlyDownload = settingsDataStore.wifiOnlyDownload.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        true,
    )

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState

    private val _currentYtDlpVersion = MutableStateFlow<String?>(null)
    val currentYtDlpVersion: StateFlow<String?> = _currentYtDlpVersion

    init {
        refreshCurrentYtDlpVersion()
    }

    /**
     * 读取当前已安装的 yt-dlp 版本号（来自库 SharedPrefs 的 dlpVersion）。
     * 未安装或读取失败时为 null。仅用于设置页展示。
     */
    private fun refreshCurrentYtDlpVersion() {
        viewModelScope.launch {
            val version = withContext(Dispatchers.IO) {
                runCatching { YoutubeDL.getInstance().version(getApplication()) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
            _currentYtDlpVersion.value = version
        }
    }

    private val _historyRestoreState = MutableStateFlow<HistoryRestoreState>(HistoryRestoreState.Idle)
    val historyRestoreState: StateFlow<HistoryRestoreState> = _historyRestoreState

    /**
     * 更新保存目录
     */
    fun setSaveLocation(uri: String) {
        viewModelScope.launch {
            settingsDataStore.setSaveLocation(uri)
            _historyRestoreState.value = HistoryRestoreState.Scanning
            _historyRestoreState.value = try {
                HistoryRestoreState.Success(restoreHistoryFromDirectory(uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "扫描下载目录失败", e)
                HistoryRestoreState.Error(e.message ?: getApplication<Application>().getString(R.string.error_directory_unreadable))
            }
        }
    }

    private suspend fun restoreHistoryFromDirectory(uri: String): Int = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(getApplication(), uri.toUri())
            ?: throw IOException(getApplication<Application>().getString(R.string.error_directory_inaccessible))
        if (!root.exists() || !root.isDirectory) {
            throw IOException(getApplication<Application>().getString(R.string.error_directory_unavailable))
        }

        val existing = settingsDataStore.downloadHistory.first()
            ?.let(DownloadRecordCodec::decodeHistory)
            .orEmpty()
        val existingUris = existing.mapTo(mutableSetOf(), DownloadHistoryItem::fileUri)
        val restored = mutableListOf<DownloadHistoryItem>()
        // 早期版本的记录没有文件大小，扫描时顺带补齐（仅一次 length() 调用，代价远低于读时长）
        val backfilledSizes = mutableMapOf<String, Long>()

        fun visit(file: DocumentFile, platform: String) {
            val uriString = file.uri.toString()
            if (uriString in existingUris) {
                if (file.isFile) file.length().takeIf { it > 0 }?.let { backfilledSizes[uriString] = it }
                return
            }
            file.toHistoryItem(platform, existingUris)?.let(restored::add)
        }

        root.listFiles().forEach { child ->
            if (child.isDirectory) {
                val platform = child.name?.takeIf { it in PLATFORM_FOLDERS } ?: OTHER_PLATFORM
                child.listFiles().forEach { file -> visit(file, platform) }
            } else {
                visit(child, OTHER_PLATFORM)
            }
        }

        val merged = (existing.map { item ->
            if (item.fileSizeBytes > 0) {
                item
            } else {
                backfilledSizes[item.fileUri]?.let { item.copy(fileSizeBytes = it) } ?: item
            }
        } + restored)
            .distinctBy(DownloadHistoryItem::fileUri)
            .sortedByDescending(DownloadHistoryItem::timestamp)
        settingsDataStore.saveDownloadHistory(DownloadRecordCodec.encodeHistory(merged))
        restored.size
    }

    private fun DocumentFile.toHistoryItem(
        platform: String,
        knownUris: MutableSet<String>,
    ): DownloadHistoryItem? {
        if (!isFile || !isVideoFile() || length() <= 0) return null
        val uriString = uri.toString()
        if (!knownUris.add(uriString)) return null
        val name = name?.takeIf(String::isNotBlank) ?: return null
        val durationMillis = readVideoDurationMillis(uri)
        return DownloadHistoryItem(
            id = UUID.randomUUID().toString(),
            title = name.substringBeforeLast('.').ifBlank { name },
            thumbnailUrl = null,
            fileName = name,
            fileUri = uriString,
            videoUrl = "",
            webpageUrl = "",
            timestamp = lastModified().takeIf { it > 0 } ?: System.currentTimeMillis(),
            platform = platform,
            durationMillis = durationMillis,
            fileSizeBytes = length(),
        )
    }

    /**
     * 使用 MediaMetadataRetriever 读取本地视频时长（毫秒）。
     * 在 [Dispatchers.IO] 协程内调用；读取失败或容器不支持时返回 null。
     */
    private fun readVideoDurationMillis(uri: android.net.Uri): Long? = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(getApplication(), uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
        }
    }.getOrNull()

    private fun DocumentFile.isVideoFile(): Boolean {
        return isRecoverableVideoFile(name, type)
    }

    /**
     * 更新首选画质
     */
    fun setPreferredQuality(quality: String) {
        viewModelScope.launch {
            settingsDataStore.setPreferredQuality(quality)
        }
    }

    /**
     * 手动更新 yt-dlp
     */
    fun updateYoutubeDl() {
        if (_updateState.value is UpdateState.Updating) return
        _updateState.value = UpdateState.Updating

        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    YtDlpEngine.ensureInitialized(getApplication())
                    YoutubeDL.getInstance().updateYoutubeDL(
                        getApplication(),
                        YoutubeDL.UpdateChannel.STABLE
                    )
                }
                // 更新成功后刷新当前版本号，让 UI 立即展示新版本
                refreshCurrentYtDlpVersion()
                val newVersion = _currentYtDlpVersion.value
                _updateState.value = if (newVersion != null) {
                    UpdateState.Success(
                        getApplication<Application>().getString(R.string.settings_update_success_version, newVersion)
                    )
                } else {
                    UpdateState.Success(
                        getApplication<Application>().getString(R.string.settings_update_success)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SettingsViewModel", "yt-dlp update failed", e)
                _updateState.value = UpdateState.Error(e.detailedMessage())
            }
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch {
            settingsDataStore.setThemeMode(mode)
        }
    }

    fun setWifiOnlyDownload(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setWifiOnlyDownload(enabled)
        }
    }

    private companion object {
        const val TAG = "SettingsViewModel"
        const val OTHER_PLATFORM = "其他"
        val PLATFORM_FOLDERS = setOf("Bilibili", "X", "Instagram", "YouTube", OTHER_PLATFORM)
    }

}

internal fun isRecoverableVideoFile(name: String?, mimeType: String?): Boolean {
    if (mimeType?.startsWith("video/", ignoreCase = true) == true) return true
    val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
    return extension in RECOVERABLE_VIDEO_EXTENSIONS
}

private val RECOVERABLE_VIDEO_EXTENSIONS =
    setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts")
