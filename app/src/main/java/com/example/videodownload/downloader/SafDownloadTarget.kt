package com.example.videodownload.downloader

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.example.videodownload.R
import java.io.IOException

/** SAF 保存目标的公共处理：目录解析、文件名清洗与目标文件创建，供两个下载引擎共用。 */
internal object SafDownloadTarget {

    private val ILLEGAL_CHAR_REGEX = Regex("[/\\\\:*?\"<>|]")
    private const val MAX_FILE_NAME_LENGTH = 120

    fun sanitizeBaseName(name: String): String = name.replace(ILLEGAL_CHAR_REGEX, "_")
        .trim()
        .trimEnd('.')
        .take(MAX_FILE_NAME_LENGTH)
        .ifEmpty { "video" }

    fun sanitizeExt(ext: String): String =
        ext.lowercase().filter(Char::isLetterOrDigit).ifEmpty { "mp4" }

    fun mimeType(ext: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
            ?: when (ext.lowercase()) {
                "mkv" -> "video/x-matroska"
                else -> "video/*"
            }

    /** 解析保存目录；指定平台子目录时按需创建。失败抛出带本地化文案的 [IOException]。 */
    fun resolveDirectory(context: Context, directoryUri: Uri, platformFolder: String?): DocumentFile {
        val rootDir = DocumentFile.fromTreeUri(context, directoryUri)
            ?: throw IOException(context.getString(R.string.error_save_directory_access))
        return platformFolder?.let { folderName ->
            rootDir.findFile(folderName)?.takeIf { it.isDirectory }
                ?: rootDir.createDirectory(folderName)
                ?: throw IOException(context.getString(R.string.error_create_platform_directory, folderName))
        } ?: rootDir
    }

    /** 在目录下创建目标文件，名称需已经过 [sanitizeBaseName]/[sanitizeExt] 处理。 */
    fun createFile(context: Context, dir: DocumentFile, baseName: String, ext: String): DocumentFile =
        dir.createFile(mimeType(ext), "$baseName.$ext")
            ?: throw IOException(context.getString(R.string.error_create_file))
}
