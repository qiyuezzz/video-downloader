package com.example.videodownload.data.model

/** 可恢复的下载任务。 */
data class DownloadTask(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val state: DownloadState,
    val videoUrl: String,
    val webpageUrl: String,
    val fileName: String = "",
    val ext: String = "mp4",
    /** 解析得到的格式 id；ext 为 m3u8 时由 yt-dlp 引擎按它下载。 */
    val formatId: String = "",
    val directoryUri: String = "",
    val fileUri: String = "",
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val workId: String = "",
    val startedAtMillis: Long = 0,
    val finishedAtMillis: Long = 0,
    /** 视频时长，毫秒；解析器无法获取时为 null。 */
    val durationMillis: Long? = null,
    /** 实时下载速度（字节/秒），仅下载中有效；不持久化，重启后从 0 重新估算。 */
    val speedBytesPerSecond: Long = 0,
    /** WorkManager 已重试次数；大于 0 时界面提示自动重试中。不持久化。 */
    val retryAttempt: Int = 0,
)

/** 已完成下载的历史记录。 */
data class DownloadHistoryItem(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val fileName: String,
    val fileUri: String,
    val videoUrl: String,
    val webpageUrl: String,
    val timestamp: Long,
    /** 扫描本地文件恢复历史时保存平台分类；旧记录为空时仍根据网页地址判断。 */
    val platform: String = "",
    /** 视频时长，毫秒；扫描恢复的视频由 MediaMetadataRetriever 读取，无法读取时为 null。 */
    val durationMillis: Long? = null,
    /** 文件字节数；用于按大小排序与展示，未知时为 0。 */
    val fileSizeBytes: Long = 0,
)
