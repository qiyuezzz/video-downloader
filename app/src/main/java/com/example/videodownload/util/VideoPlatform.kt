package com.example.videodownload.util

/** 根据原始页面地址确定下载文件夹。 */
object VideoPlatform {

    /** 下载/预览的请求是否指向 B 站资源：视频直链域名或原始页面任一命中即视为 B 站。 */
    fun isBilibiliVideo(videoUrl: String, webpageUrl: String?): Boolean =
        videoUrl.contains("bilivideo.com", ignoreCase = true) ||
            webpageUrl?.contains("bilibili.com", ignoreCase = true) == true

    fun folderName(url: String): String = when {
        url.contains("bilibili.com", ignoreCase = true) ||
            url.contains("b23.tv", ignoreCase = true) -> "Bilibili"
        url.contains("x.com", ignoreCase = true) ||
            url.contains("twitter.com", ignoreCase = true) -> "X"
        url.contains("instagram.com", ignoreCase = true) -> "Instagram"
        url.contains("youtube.com", ignoreCase = true) ||
            url.contains("youtu.be", ignoreCase = true) -> "YouTube"
        else -> "其他"
    }
}
