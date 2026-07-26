package com.example.videodownload.util

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

/** 从本地视频文件读取元数据，供下载完成与目录扫描共用。 */
object VideoMetadata {

    /**
     * 读取视频时长（毫秒）。应在 IO 协程内调用；
     * 文件不可读或容器不支持时返回 null。
     */
    fun durationMillis(context: Context, uri: Uri): Long? = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
        }
    }.getOrNull()

    /** 读取文件字节数；不可读时返回 0。应在 IO 协程内调用。 */
    fun sizeBytes(context: Context, uri: Uri): Long = runCatching {
        DocumentFile.fromSingleUri(context, uri)?.length() ?: 0L
    }.getOrDefault(0L).coerceAtLeast(0L)
}
