package com.example.videodownload.data.model

/**
 * 视频下载状态
 */
sealed class DownloadState {
    data object Idle : DownloadState()
    data class Progress(
        val percent: Int,
        val fileUri: String? = null,
        val downloadedBytes: Long = 0,
        val totalBytes: Long = 0,
    ) : DownloadState()
    data class Success(val fileName: String, val fileUri: String? = null) : DownloadState()

    /**
     * 下载失败。[retryable] 表示是否属于网络抖动等临时故障，
     * 由 Worker 决定是否交给 WorkManager 自动重试。
     */
    data class Error(val message: String, val retryable: Boolean = false) : DownloadState()
    data object Interrupted : DownloadState()
}

/**
 * 视频画质格式信息
 */
data class VideoFormat(
    val formatId: String,
    val quality: String,
    val ext: String,
    val filesize: Long?,
    val url: String,
    val height: Int = 0,
    val thumbnailUrl: String? = null,
) {
    /** 显示用标签，如 "720p (mp4)" */
    val displayLabel: String get() = "$quality ($ext)"
}

/**
 * 视频解析结果
 */
data class VideoInfo(
    val title: String,
    val thumbnailUrl: String?,
    val formats: List<VideoFormat>,
    val webpageUrl: String,
    /** 视频时长，毫秒；解析器无法获取时为 null。 */
    val durationMillis: Long? = null,
)
