package com.example.videodownload.ui.home

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import com.example.videodownload.data.DownloadRecordCodec
import com.example.videodownload.R
import com.example.videodownload.data.PlaybackPositionCodec
import com.example.videodownload.data.SettingsDataStore
import com.example.videodownload.data.model.DownloadHistoryItem
import com.example.videodownload.data.model.DownloadState
import com.example.videodownload.data.model.DownloadTask
import com.example.videodownload.data.model.VideoFormat
import com.example.videodownload.data.model.VideoInfo
import com.example.videodownload.downloader.SafDownloadTarget
import com.example.videodownload.downloader.VideoDownloadWorker
import com.example.videodownload.downloader.DownloadProgress
import com.example.videodownload.downloader.YtDlpDownloader
import com.example.videodownload.parser.BilibiliNativeParser
import com.example.videodownload.parser.InstagramAnonymousParser
import com.example.videodownload.parser.ParseCoordinator
import com.example.videodownload.parser.TwitterApiParser
import com.example.videodownload.parser.YtDlpParser
import com.example.videodownload.util.NetworkMonitor
import com.example.videodownload.util.StorageSpace
import com.example.videodownload.util.UrlNormalizer
import com.example.videodownload.util.VideoMetadata
import com.example.videodownload.util.VideoPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 主页 ViewModel
 */
class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val workManager = WorkManager.getInstance(application)
    private val workObservers = mutableMapOf<String, Job>()
    /** 每任务最近一次进度采样（elapsedRealtime 毫秒 → 已下载字节），用于估算速度；不持久化。 */
    private val progressSamples = mutableMapOf<String, Pair<Long, Long>>()
    private val settingsDataStore = SettingsDataStore(application)
    private val parseCoordinator = ParseCoordinator(
        specializedParsers = listOf(
            TwitterApiParser(),
            BilibiliNativeParser(),
            InstagramAnonymousParser(context = application),
        ),
        fallbackParser = YtDlpParser(application),
    )
    private val urlNormalizer = UrlNormalizer()

    private val _parseState = MutableStateFlow<ParseState>(ParseState.Idle)
    val parseState: StateFlow<ParseState> = _parseState

    private val _uiEvent = MutableSharedFlow<HomeEvent>()
    val uiEvent: SharedFlow<HomeEvent> = _uiEvent

    private val _downloadTasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val downloadTasks: StateFlow<List<DownloadTask>> = _downloadTasks

    private val _history = MutableStateFlow<List<DownloadHistoryItem>>(emptyList())
    val history: StateFlow<List<DownloadHistoryItem>> = _history

    val historyLayout: StateFlow<Int> = settingsDataStore.historyLayout.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        SettingsDataStore.HISTORY_LAYOUT_LIST,
    )

    val historyShowTitle: StateFlow<Boolean> = settingsDataStore.historyShowTitle.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        true,
    )

    val wifiOnlyDownload: StateFlow<Boolean> = settingsDataStore.wifiOnlyDownload.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        true,
    )

    /** 设置页的默认画质偏好，用于解析后自动预选格式。 */
    val preferredQuality: StateFlow<String> = settingsDataStore.preferredQuality.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        SettingsDataStore.QUALITY_BEST,
    )

    /** 本地视频排序方式。 */
    val historySort: StateFlow<Int> = settingsDataStore.historySort.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        SettingsDataStore.HISTORY_SORT_TIME,
    )

    /** 本地视频排序方向，true 为降序。 */
    val historySortDescending: StateFlow<Boolean> = settingsDataStore.historySortDescending.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        true,
    )

    private val _historyQuery = MutableStateFlow("")
    /** 本地视频搜索关键词，按标题与文件名匹配。 */
    val historyQuery: StateFlow<String> = _historyQuery

    private val _clipboardUrl = MutableStateFlow<String?>(null)
    val clipboardUrl: StateFlow<String?> = _clipboardUrl

    init {
        viewModelScope.launch {
            settingsDataStore.downloadHistory.collectLatest { json ->
                _history.value = json?.let(DownloadRecordCodec::decodeHistory).orEmpty()
            }
        }
        viewModelScope.launch {
            restoreActiveDownloads()
        }
    }

    // ==================== 活跃任务持久化 ====================

    /**
     * 恢复上次退出时未完成的下载任务
     */
    private suspend fun restoreActiveDownloads() {
        val json = settingsDataStore.activeDownloads.first() ?: return
        val tasks = DownloadRecordCodec.decodeActiveTasks(json)
        if (tasks.isEmpty()) return

        _downloadTasks.value = tasks.map {
            it.copy(
                state = DownloadState.Interrupted,
                finishedAtMillis = it.finishedAtMillis.takeIf { time -> time > 0 }
                    ?: System.currentTimeMillis(),
            )
        }
        tasks.forEach { task ->
            if (task.workId.isNotEmpty()) {
                observeWork(task.id, task.workId)
            }
        }
    }

    /**
     * 将活跃下载任务序列化为 JSON 并持久化
     */
    private suspend fun saveActiveDownloads() {
        settingsDataStore.saveActiveDownloads(
            DownloadRecordCodec.encodeActiveTasks(_downloadTasks.value)
        )
    }

    /** 按 id 更新单个任务；任务不存在时不做任何事。 */
    private fun updateTask(taskId: String, transform: (DownloadTask) -> DownloadTask) {
        _downloadTasks.update { current ->
            current.map { if (it.id == taskId) transform(it) else it }
        }
    }

    /** 将任务置为错误态并持久化。 */
    private suspend fun failTask(taskId: String, message: String) {
        progressSamples.remove(taskId)
        updateTask(taskId) { it.copy(state = DownloadState.Error(message), speedBytesPerSecond = 0) }
        saveActiveDownloads()
    }

    /** 用相邻两次进度采样估算下载速度（字节/秒），指数平滑避免数字跳动。 */
    private fun updateSpeedSample(taskId: String, downloadedBytes: Long, previousSpeed: Long): Long {
        val now = SystemClock.elapsedRealtime()
        val previous = progressSamples[taskId]
        progressSamples[taskId] = now to downloadedBytes
        if (previous == null) return previousSpeed
        val deltaMs = now - previous.first
        val deltaBytes = downloadedBytes - previous.second
        if (deltaMs <= 0 || deltaBytes < 0) return previousSpeed
        val instant = deltaBytes * 1000 / deltaMs
        return if (previousSpeed > 0) (previousSpeed * 7 + instant * 3) / 10 else instant
    }

    // ==================== 历史记录 ====================

    private suspend fun saveHistory() {
        settingsDataStore.saveDownloadHistory(DownloadRecordCodec.encodeHistory(_history.value))
    }

    private fun addToHistory(task: DownloadTask, successState: DownloadState.Success) {
        val completedUri = successState.fileUri.orEmpty()
        if (completedUri.isNotEmpty() && _history.value.any { it.fileUri == completedUri }) return
        val newItem = DownloadHistoryItem(
            id = UUID.randomUUID().toString(),
            title = task.title,
            thumbnailUrl = task.thumbnailUrl,
            fileName = successState.fileName,
            fileUri = successState.fileUri ?: "",
            videoUrl = task.videoUrl,
            webpageUrl = task.webpageUrl,
            timestamp = System.currentTimeMillis(),
            platform = VideoPlatform.folderName(task.webpageUrl),
            durationMillis = task.durationMillis,
            fileSizeBytes = task.totalBytes.takeIf { it > 0 } ?: task.downloadedBytes,
        )
        _history.update { current -> listOf(newItem) + current }
        viewModelScope.launch {
            saveHistory()
            backfillHistoryMetadata(newItem)
        }
    }

    /**
     * 补齐历史记录中缺失的时长与大小。
     * m3u8 走 yt-dlp 引擎下载，解析结果可能没有时长，进度也不回报字节数，
     * 直接读已落盘的文件即可，无需等用户重新扫描目录。
     */
    private suspend fun backfillHistoryMetadata(item: DownloadHistoryItem) {
        if (item.fileUri.isEmpty()) return
        if (item.durationMillis != null && item.fileSizeBytes > 0) return

        val uri = item.fileUri.toUri()
        val duration = item.durationMillis ?: withContext(Dispatchers.IO) {
            VideoMetadata.durationMillis(getApplication(), uri)
        }
        val size = item.fileSizeBytes.takeIf { it > 0 } ?: withContext(Dispatchers.IO) {
            VideoMetadata.sizeBytes(getApplication(), uri)
        }
        if (duration == item.durationMillis && size == item.fileSizeBytes) return

        _history.update { current ->
            current.map {
                if (it.id == item.id) {
                    it.copy(durationMillis = duration, fileSizeBytes = size)
                } else {
                    it
                }
            }
        }
        saveHistory()
    }

    fun removeHistoryItem(itemId: String, deleteFile: Boolean = false) {
        removeHistoryItems(listOf(itemId), deleteFile)
    }

    fun removeHistoryItems(itemIds: List<String>, deleteFile: Boolean = false) {
        val itemsToRemove = _history.value.filter { it.id in itemIds }

        if (deleteFile) {
            viewModelScope.launch(Dispatchers.IO) {
                itemsToRemove.forEach { item ->
                    try {
                        val uri = item.fileUri.toUri()
                        androidx.documentfile.provider.DocumentFile.fromSingleUri(getApplication(), uri)?.delete()
                    } catch (e: Exception) {
                        Log.w(TAG, "删除历史文件失败", e)
                    }
                }
            }
        }

        _history.update { current -> current.filter { it.id !in itemIds } }
        viewModelScope.launch { saveHistory() }
    }


    /**
     * 从剪贴板读取纯文本
     */
    private fun readClipboardText(): String? {
        val clipboard =
            getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        return if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).text?.toString()
        } else null
    }

    /**
     * 一键粘贴并解析
     */
    fun pasteAndParse() {
        val text = readClipboardText() ?: return
        if (urlNormalizer.extract(text) != null) {
            parseUrl(text)
        }
    }

    /**
     * 从剪贴板读取链接
     */
    fun readClipboard() {
        _clipboardUrl.value = readClipboardText()?.let(urlNormalizer::extract)
    }

    /**
     * 解析链接 - 优先使用专用 API (应对推特限制级/多视频)，然后回退到 yt-dlp
     */
    fun parseUrl(rawInput: String) {
        val rawUrl = urlNormalizer.extract(rawInput)
        if (rawUrl == null) {
            _parseState.value = ParseState.Error(getApplication<Application>().getString(R.string.error_invalid_url))
            return
        }

        _parseState.value = ParseState.Loading

        viewModelScope.launch {
            try {
                val url = urlNormalizer.normalize(rawUrl)
                val videoInfo = parseCoordinator.parse(url)
                if (videoInfo != null) {
                    _parseState.value = ParseState.Success(videoInfo)
                    _uiEvent.emit(HomeEvent.ShowDownloadOptions)
                } else {
                    _parseState.value = ParseState.Error(getApplication<Application>().getString(R.string.error_no_formats))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: ""
                val friendlyMessage = when {
                    message.contains("412") -> getApplication<Application>().getString(R.string.error_bilibili_412)
                    message.contains("403") -> getApplication<Application>().getString(R.string.error_access_403)
                    message.contains("Incomplete YouTube ID") -> getApplication<Application>().getString(R.string.error_invalid_link)
                    message.contains("No video could be found in this tweet", ignoreCase = true) ->
                        getApplication<Application>().getString(R.string.error_twitter_no_video)
                    message.contains("Instagram sent an empty media response", ignoreCase = true) ->
                        getApplication<Application>().getString(R.string.error_instagram_no_video)
                    else -> getApplication<Application>().getString(
                        R.string.error_parse,
                        e.message ?: getApplication<Application>().getString(R.string.error_unknown),
                    )
                }
                _parseState.value = ParseState.Error(friendlyMessage)
            }
        }
    }

    /**
     * 批量下载视频 - 增加精准重复检测
     */
    fun downloadVideos(videoInfo: VideoInfo, formats: List<VideoFormat>, force: Boolean = false) {
        if (!force) {
            // 精准检测：检查视频文件URL或原始帖子链接是否已存在
            val selectedUrls = formats.map { it.url }.toSet()
            val webpageUrl = videoInfo.webpageUrl
            val alreadyDownloaded = _history.value.any { historyItem ->
                historyItem.videoUrl in selectedUrls || // 视频文件URL匹配
                (webpageUrl.isNotEmpty() && historyItem.webpageUrl == webpageUrl) // 原始帖子链接匹配
            }

            if (alreadyDownloaded) {
                viewModelScope.launch {
                    _uiEvent.emit(HomeEvent.ShowDuplicateConfirm(videoInfo, formats))
                }
                return
            }
        }
        // force=true 表示用户已通过重复确认或 WiFi 确认，直接下载；否则先做 WiFi 校验
        if (force) {
            executeDownload(videoInfo, formats)
        } else {
            viewModelScope.launch {
                if (shouldConfirmForWifi()) {
                    _uiEvent.emit(HomeEvent.ShowWifiConfirm(videoInfo, formats))
                } else {
                    executeDownload(videoInfo, formats)
                }
            }
        }
    }

    /** 用户在非 WiFi 确认弹窗中点击"继续下载"后调用。 */
    fun confirmDownloadOnWifi(videoInfo: VideoInfo, formats: List<VideoFormat>) {
        executeDownload(videoInfo, formats)
    }

    /**
     * 是否需要在当前网络环境下提示 WiFi 确认。
     * 仅当用户开启"仅 WiFi 下载"且当前非 WiFi 时返回 true。
     */
    private suspend fun shouldConfirmForWifi(): Boolean {
        if (!settingsDataStore.wifiOnlyDownload.first()) return false
        return withContext(Dispatchers.IO) {
            !NetworkMonitor.isWifiConnected(getApplication())
        }
    }

    /** 用户在空间不足确认弹窗中点击"仍要下载"后调用。 */
    fun confirmDownloadOnStorage(videoInfo: VideoInfo, formats: List<VideoFormat>) {
        executeDownload(videoInfo, formats, skipStorageCheck = true)
    }

    private fun executeDownload(
        videoInfo: VideoInfo,
        formats: List<VideoFormat>,
        skipStorageCheck: Boolean = false,
    ) {
        viewModelScope.launch {
            val saveUri = settingsDataStore.saveLocation.first()
            if (saveUri == null) {
                _parseState.value = ParseState.Error(getApplication<Application>().getString(R.string.error_choose_directory_first))
                return@launch
            }

            // 已知文件大小时预检目标存储的可用空间；无法探测（云端目录等）则不拦截
            if (!skipStorageCheck) {
                val requiredBytes = formats.sumOf { it.filesize ?: 0L }
                if (requiredBytes > 0) {
                    val availableBytes = withContext(Dispatchers.IO) {
                        StorageSpace.availableBytes(getApplication(), saveUri.toUri())
                    }
                    if (availableBytes != null && availableBytes < requiredBytes + STORAGE_MARGIN_BYTES) {
                        _uiEvent.emit(
                            HomeEvent.ShowStorageConfirm(videoInfo, formats, requiredBytes, availableBytes)
                        )
                        return@launch
                    }
                }
            }

            for ((index, format) in formats.withIndex()) {
                val suffix = if (formats.size > 1) "_${index + 1}" else ""
                val fileName = "${videoInfo.title}$suffix"
                val taskId = UUID.randomUUID().toString()

                val newTask = DownloadTask(
                    id = taskId,
                    title = fileName,
                    thumbnailUrl = format.thumbnailUrl ?: videoInfo.thumbnailUrl,
                    state = DownloadState.Idle,
                    videoUrl = format.url,
                    webpageUrl = videoInfo.webpageUrl,
                    fileName = fileName,
                    ext = format.ext,
                    formatId = format.formatId,
                    directoryUri = saveUri,
                    totalBytes = format.filesize ?: 0,
                    startedAtMillis = System.currentTimeMillis(),
                    durationMillis = videoInfo.durationMillis,
                )

                _downloadTasks.update { current -> listOf(newTask) + current }
                enqueueDownload(newTask)
            }
        }
    }

    /**
     * 恢复所有中断/失败的下载
     */
    fun resumeAllDownloads() {
        viewModelScope.launch {
            if (shouldConfirmForWifi()) {
                _uiEvent.emit(HomeEvent.ShowWifiResumeAllConfirm)
            } else {
                resumeAllDownloadsInternal()
            }
        }
    }

    /** 用户在非 WiFi 确认弹窗中点击"全部继续"后调用。 */
    fun confirmResumeAllOnWifi() {
        resumeAllDownloadsInternal()
    }

    private fun resumeAllDownloadsInternal() {
        val tasksToResume = _downloadTasks.value.filter {
            it.state is DownloadState.Interrupted || it.state is DownloadState.Error
        }
        tasksToResume.forEach { resumeDownloadInternal(it.id) }
    }

    /** 暂停所有排队中或正在进行的下载。 */
    fun pauseAllDownloads() {
        val taskIds = _downloadTasks.value
            .filter { it.state is DownloadState.Idle || it.state is DownloadState.Progress }
            .map(DownloadTask::id)
        taskIds.forEach(::pauseDownload)
    }

    /**
     * 恢复中断的下载
     */
    fun resumeDownload(taskId: String) {
        viewModelScope.launch {
            if (shouldConfirmForWifi()) {
                _uiEvent.emit(HomeEvent.ShowWifiResumeConfirm(taskId))
            } else {
                resumeDownloadInternal(taskId)
            }
        }
    }

    /** 用户在非 WiFi 确认弹窗中点击"继续下载"后调用。 */
    fun confirmResumeOnWifi(taskId: String) {
        resumeDownloadInternal(taskId)
    }

    private fun resumeDownloadInternal(taskId: String) {
        val task = _downloadTasks.value.find { it.id == taskId } ?: return
        if (task.state !is DownloadState.Interrupted && task.state !is DownloadState.Error) return

        viewModelScope.launch {
            val directoryUri = task.directoryUri.ifEmpty {
                settingsDataStore.saveLocation.first() ?: return@launch
            }

            // 获取已下载的文件大小
            val existingFileUri = if (task.fileUri.isNotEmpty()) task.fileUri.toUri() else null
            var downloadedBytes = 0L
            if (existingFileUri != null) {
                try {
                    val file = DocumentFile.fromSingleUri(getApplication(), existingFileUri)
                    if (file != null && file.exists()) {
                        downloadedBytes = file.length()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "读取断点文件大小失败", e)
                }
            }

            val resumableTask = task.copy(
                directoryUri = directoryUri,
                state = DownloadState.Progress(
                    percent = if (task.totalBytes > 0) {
                        DownloadProgress.percent(downloadedBytes, task.totalBytes)
                    } else {
                        -1
                    },
                    fileUri = task.fileUri.ifEmpty { null },
                    downloadedBytes = downloadedBytes,
                    totalBytes = task.totalBytes,
                ),
                downloadedBytes = downloadedBytes,
                startedAtMillis = task.startedAtMillis.takeIf { it > 0 }
                    ?: System.currentTimeMillis(),
                finishedAtMillis = 0,
                speedBytesPerSecond = 0,
            )
            progressSamples.remove(taskId)
            updateTask(taskId) { resumableTask }
            enqueueDownload(resumableTask, downloadedBytes)
        }
    }

    /**
     * 暂停排队中或正在进行的下载，并保留已写入文件供后续续传。
     */
    fun pauseDownload(taskId: String) {
        val task = _downloadTasks.value.find { it.id == taskId } ?: return
        if (task.state !is DownloadState.Idle && task.state !is DownloadState.Progress) return

        task.workId.takeIf(String::isNotEmpty)
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?.let(workManager::cancelWorkById)
        workObservers.remove(taskId)?.cancel()
        progressSamples.remove(taskId)

        updateTask(taskId) {
            it.copy(
                state = DownloadState.Interrupted,
                finishedAtMillis = System.currentTimeMillis(),
                speedBytesPerSecond = 0,
            )
        }
        viewModelScope.launch { saveActiveDownloads() }
    }

    // ==================== 播放进度 ====================

    /** 读取该视频上次播放到的位置（毫秒）；无记录返回 0。 */
    suspend fun playbackPosition(fileUri: String): Long {
        val json = settingsDataStore.playbackPositions.first() ?: return 0
        return PlaybackPositionCodec.decode(json)[fileUri]?.positionMs ?: 0
    }

    /** 记录播放进度；[positionMs] 非正表示看完或回到开头，会清除该条记录。 */
    fun savePlaybackPosition(fileUri: String, positionMs: Long) {
        if (fileUri.isEmpty()) return
        viewModelScope.launch {
            val json = settingsDataStore.playbackPositions.first()
            val entries = json?.let(PlaybackPositionCodec::decode).orEmpty()
            val updated = PlaybackPositionCodec.put(
                entries,
                fileUri,
                positionMs,
                System.currentTimeMillis(),
            )
            settingsDataStore.savePlaybackPositions(PlaybackPositionCodec.encode(updated))
        }
    }

    fun setHistoryLayout(layout: Int) {
        viewModelScope.launch {
            settingsDataStore.setHistoryLayout(layout)
        }
    }

    fun setHistoryShowTitle(show: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setHistoryShowTitle(show)
        }
    }

    fun setHistorySort(sort: Int) {
        viewModelScope.launch {
            settingsDataStore.setHistorySort(sort)
        }
    }

    fun setHistoryQuery(query: String) {
        _historyQuery.value = query
    }

    /**
     * 重命名本地视频文件，成功后同步更新历史记录。
     * 新名称沿用原扩展名；重命名失败（如目录不可写）时返回 false。
     */
    fun renameHistoryItem(itemId: String, newBaseName: String, onResult: (Boolean) -> Unit) {
        val item = _history.value.find { it.id == itemId } ?: return onResult(false)
        val trimmed = newBaseName.trim()
        if (trimmed.isEmpty()) return onResult(false)

        viewModelScope.launch {
            val renamedUri = withContext(Dispatchers.IO) {
                runCatching {
                    val extension = item.fileName.substringAfterLast('.', "")
                    val safeBase = SafDownloadTarget.sanitizeBaseName(trimmed)
                    val fullName = if (extension.isEmpty()) safeBase else "$safeBase.$extension"
                    DocumentsContract.renameDocument(
                        getApplication<Application>().contentResolver,
                        item.fileUri.toUri(),
                        fullName,
                    )?.let { it to fullName }
                }.getOrNull()
            }
            if (renamedUri == null) {
                onResult(false)
                return@launch
            }
            val (newUri, newName) = renamedUri
            _history.update { current ->
                current.map {
                    if (it.id == itemId) {
                        it.copy(
                            fileName = newName,
                            fileUri = newUri.toString(),
                            title = newName.substringBeforeLast('.').ifBlank { newName },
                        )
                    } else {
                        it
                    }
                }
            }
            saveHistory()
            onResult(true)
        }
    }

    private suspend fun enqueueDownload(task: DownloadTask, downloadedBytes: Long = 0) {
        val input = VideoDownloadWorker.DownloadInput(
            videoUrl = task.videoUrl,
            fileName = task.fileName,
            ext = task.ext,
            directoryUri = task.directoryUri,
            platformFolder = VideoPlatform.folderName(task.webpageUrl),
            referer = task.webpageUrl,
            existingFileUri = task.fileUri.takeIf { it.isNotEmpty() && downloadedBytes > 0 },
            downloadedBytes = downloadedBytes,
            totalBytes = task.totalBytes,
            taskId = task.id,
            formatId = task.formatId,
        )
        val request = try {
            OneTimeWorkRequestBuilder<VideoDownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setInputData(input.toData())
                .addTag("video-download-${task.id}")
                // 临时故障由 Worker 返回 retry，这里定义退避节奏（10s、20s、40s）
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
        } catch (e: IllegalStateException) {
            failTask(task.id, getApplication<Application>().getString(R.string.error_download_input_too_large))
            Log.e(TAG, "创建后台下载任务失败", e)
            return
        }
        val workId = request.id.toString()
        updateTask(task.id) { it.copy(workId = workId) }
        saveActiveDownloads()
        try {
            workManager.enqueue(request)
        } catch (e: IllegalStateException) {
            failTask(task.id, getApplication<Application>().getString(R.string.error_submit_download))
            Log.e(TAG, "提交后台下载任务失败", e)
            return
        }
        observeWork(task.id, workId)
    }

    private fun observeWork(taskId: String, workId: String) {
        workObservers.remove(taskId)?.cancel()
        val id = runCatching { UUID.fromString(workId) }.getOrNull() ?: return
        workObservers[taskId] = viewModelScope.launch {
            try {
                workManager.getWorkInfoByIdFlow(id)
                    .distinctUntilChanged()
                    // 记录不存在时结束观察；处理完终态后同样结束
                    .transformWhile { info ->
                        if (info != null) emit(info)
                        info != null && !info.state.isFinished
                    }
                    .collect { info -> applyWorkInfo(taskId, info) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取后台下载状态失败", e)
                failTask(taskId, getApplication<Application>().getString(R.string.error_read_download_status))
            } finally {
                if (workObservers[taskId] === coroutineContext[Job]) {
                    workObservers.remove(taskId)
                }
            }
        }
    }

    private suspend fun applyWorkInfo(taskId: String, info: WorkInfo) {
        val task = _downloadTasks.value.firstOrNull { it.id == taskId } ?: return
        val updated = when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> task.copy(
                state = DownloadState.Idle,
                // runAttemptCount > 0 表示前一次因临时故障失败，正在退避等待重试
                retryAttempt = info.runAttemptCount,
            )
            WorkInfo.State.RUNNING -> {
                val fileUri = info.progress.getString(VideoDownloadWorker.KEY_FILE_URI)
                    .orEmpty().ifEmpty { task.fileUri }
                val downloadedBytes = info.progress.getLong(VideoDownloadWorker.KEY_DOWNLOADED_BYTES, 0)
                val totalBytes = info.progress.getLong(VideoDownloadWorker.KEY_TOTAL_BYTES, task.totalBytes)
                task.copy(
                    state = DownloadState.Progress(
                        info.progress.getInt(VideoDownloadWorker.KEY_PERCENT, -1),
                        fileUri.ifEmpty { null },
                        downloadedBytes,
                        totalBytes,
                    ),
                    fileUri = fileUri,
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    finishedAtMillis = 0,
                    speedBytesPerSecond = updateSpeedSample(taskId, downloadedBytes, task.speedBytesPerSecond),
                    retryAttempt = info.runAttemptCount,
                )
            }
            WorkInfo.State.SUCCEEDED -> {
                val success = DownloadState.Success(
                    info.outputData.getString(VideoDownloadWorker.KEY_FILE_NAME) ?: task.fileName,
                    info.outputData.getString(VideoDownloadWorker.KEY_FILE_URI),
                )
                val finished = task.copy(
                    state = success,
                    fileUri = success.fileUri ?: task.fileUri,
                    downloadedBytes = task.totalBytes,
                    finishedAtMillis = System.currentTimeMillis(),
                    speedBytesPerSecond = 0,
                )
                if (task.state !is DownloadState.Success) addToHistory(finished, success)
                finished
            }
            WorkInfo.State.FAILED -> task.copy(
                state = DownloadState.Error(
                    info.outputData.getString(VideoDownloadWorker.KEY_ERROR)
                        ?: getApplication<Application>().getString(R.string.error_download_failed)
                ),
                finishedAtMillis = System.currentTimeMillis(),
                speedBytesPerSecond = 0,
            )
            WorkInfo.State.CANCELLED -> task.copy(
                state = DownloadState.Interrupted,
                finishedAtMillis = System.currentTimeMillis(),
                speedBytesPerSecond = 0,
            )
        }
        if (info.state.isFinished) progressSamples.remove(taskId)
        updateTask(taskId) { updated }
        // Progress 之间的小步推进不必每次全量重写 DataStore：恢复下载时以磁盘文件实际大小为准，
        // 这里只需保证重启后的进度展示大致准确，按 10% 粒度节流；状态或文件位置变化时立即持久化。
        val previousState = task.state
        val newState = updated.state
        val progressTickOnly = previousState is DownloadState.Progress &&
            newState is DownloadState.Progress &&
            previousState.percent / 10 == newState.percent / 10 &&
            task.fileUri == updated.fileUri
        if (!progressTickOnly) {
            saveActiveDownloads()
        }
    }

    /**
     * 删除未完成的下载任务及可选清理文件
     */
    fun removeIncompleteTask(taskId: String, deleteFile: Boolean = false) {
        val task = _downloadTasks.value.find { it.id == taskId } ?: return

        val cancellation = task.workId.takeIf(String::isNotEmpty)?.let { workId ->
            runCatching { UUID.fromString(workId) }.getOrNull()?.let(workManager::cancelWorkById)
        }
        workObservers.remove(taskId)?.cancel()
        progressSamples.remove(taskId)

        if (deleteFile && task.fileUri.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    cancellation?.result?.get()
                    val uri = task.fileUri.toUri()
                    DocumentFile.fromSingleUri(getApplication(), uri)?.delete()
                } catch (e: Exception) {
                    Log.w(TAG, "删除未完成文件失败", e)
                }
            }
        }
        // 清理 yt-dlp 引擎的任务临时目录（直链任务没有该目录，删除是空操作）
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { YtDlpDownloader.tempDirFor(getApplication(), taskId).deleteRecursively() }
        }

        _downloadTasks.update { current -> current.filter { it.id != taskId } }
        viewModelScope.launch { saveActiveDownloads() }
    }

    /**
     * 重置状态
     */
    fun resetParseState() {
        _parseState.value = ParseState.Idle
        _clipboardUrl.value = null
    }

    companion object {
        private const val TAG = "HomeViewModel"

        /** 空间预检的预留余量，避免把存储写满导致系统异常。 */
        private const val STORAGE_MARGIN_BYTES = 64L * 1024 * 1024
    }

}
