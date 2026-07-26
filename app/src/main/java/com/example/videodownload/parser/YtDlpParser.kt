package com.example.videodownload.parser

import android.util.Log
import android.content.Context
import com.example.videodownload.data.model.VideoFormat
import com.example.videodownload.data.model.VideoInfo
import com.example.videodownload.util.NetworkConstants
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 基于 yt-dlp 的视频解析器
 */
class YtDlpParser(
    private val context: Context,
) : VideoParser {

    override fun supports(url: String): Boolean = true

    /**
     * 解析视频链接
     */
    override suspend fun parse(url: String): VideoInfo? = withContext(Dispatchers.IO) {
        try {
            YtDlpEngine.ensureInitialized(context)
            val request = YoutubeDLRequest(url)
            applySiteOptions(request, url)

            // 获取视频信息，相当于 yt-dlp --dump-json
            val streamInfo = YoutubeDL.getInstance().getInfo(request)
            val formats = mutableListOf<VideoFormat>()
            
            // 过滤并转换格式
            streamInfo.formats?.forEach { format ->
                val ext = format.ext ?: return@forEach
                val vcodec = format.vcodec
                val urlFormat = format.url ?: return@forEach

                // m3u8/HLS 交由 yt-dlp 下载引擎处理；URL 是 HLS 但 ext 标错的统一归一为 m3u8，
                // 避免走普通 GET 下载得到坏文件。
                val normalizedExt = if (isHlsUrl(urlFormat)) "m3u8" else ext
                if ((normalizedExt == "mp4" || normalizedExt == "webm" || normalizedExt == "m3u8") && vcodec != "none") {
                    // yt-dlp 返回的高度
                    val height = format.height ?: 0
                    val filesize = if (format.fileSize > 0) format.fileSize else null

                    formats.add(
                        VideoFormat(
                            formatId = format.formatId ?: "unknown",
                            quality = if (height > 0) "${height}p" else "Video",
                            ext = normalizedExt,
                            filesize = filesize,
                            url = urlFormat,
                            height = height,
                            thumbnailUrl = streamInfo.thumbnail
                        )
                    )
                }
            }

            // 按高度降序排序；同高度优先保留直链文件而不是 m3u8
            formats.sortWith(compareByDescending<VideoFormat> { it.height }.thenBy { it.ext == "m3u8" })

            // 去重，同一个画质保留一个
            val distinctFormats = formats.distinctBy { it.height }.toMutableList()
            
            // 如果没有提取到具体格式，但主链接存在，提供一个默认选项
            val fallbackUrl = streamInfo.url
            if (distinctFormats.isEmpty() && !fallbackUrl.isNullOrBlank()) {
                val fallbackExt = streamInfo.ext ?: "mp4"
                distinctFormats.add(
                    VideoFormat(
                        formatId = "default",
                        quality = "Default",
                        ext = if (isHlsUrl(fallbackUrl)) "m3u8" else fallbackExt,
                        filesize = null,
                        url = fallbackUrl,
                        height = 0,
                        thumbnailUrl = streamInfo.thumbnail
                    )
                )
            }

            if (distinctFormats.isEmpty()) return@withContext null

            return@withContext VideoInfo(
                title = streamInfo.title ?: "Unknown Video",
                thumbnailUrl = streamInfo.thumbnail,
                formats = distinctFormats,
                webpageUrl = url,
                durationMillis = streamInfo.duration
                    ?.takeIf { it > 0 }
                    ?.toLong()
                    ?.times(1000L),
            )
        } catch (e: Exception) {
            Log.w("YtDlpParser", "yt-dlp 解析失败", e)
            // 重新抛出异常，让上层捕获并显示
            throw e
        }
    }

    internal companion object {

        fun isHlsUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains(".m3u8") || lower.contains("format=m3u8")
        }

        /** 站点相关的 yt-dlp 请求调优，信息解析与下载引擎共用。 */
        fun applySiteOptions(request: YoutubeDLRequest, url: String) {
            request.addOption("--no-check-certificate")
            request.addOption("--add-header", "Accept-Language:zh-CN,zh;q=0.9,en;q=0.8")

            if (url.contains("bilibili.com") || url.contains("b23.tv")) {
                request.addOption("--add-header", "Referer:${NetworkConstants.BILIBILI_BASE_URL}")
                request.addOption("--allow-unplayable-formats")
                request.addOption("--user-agent", NetworkConstants.USER_AGENT_DESKTOP)
            } else if (TwitterApiParser.extractTweetReference(url) != null ||
                url.contains("x.com/i/status/", ignoreCase = true) ||
                url.contains("twitter.com/i/status/", ignoreCase = true)
            ) {
                // GraphQL 匿名接口容易把公开视频误判为无媒体，优先使用官方嵌入页的 syndication 数据。
                request.addOption("--extractor-args", "twitter:api=syndication")
                request.addOption("--user-agent", "Googlebot")
            } else {
                request.addOption("--user-agent", NetworkConstants.USER_AGENT)
            }
        }
    }
}
