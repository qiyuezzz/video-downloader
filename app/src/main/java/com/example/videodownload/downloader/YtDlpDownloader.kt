package com.example.videodownload.downloader

import android.content.Context
import android.net.Uri
import com.example.videodownload.R
import com.example.videodownload.data.model.DownloadState
import com.example.videodownload.parser.YtDlpEngine
import com.example.videodownload.parser.YtDlpParser
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/**
 * 基于 yt-dlp 的下载引擎，用于 m3u8/HLS 等无法直接 GET 的流媒体格式：
 * yt-dlp 按 formatId 重新提取并下载（分片、解密、合并均由引擎处理）到应用私有临时目录，
 * 完成后以流式复制写入用户的 SAF 保存目录，最后清理临时目录。
 * 临时目录按任务 id 隔离，暂停/重启后重跑会通过 `--continue` 复用已下载的分片。
 */
class YtDlpDownloader(private val context: Context) {

    fun downloadFlow(
        webpageUrl: String,
        formatId: String,
        fileName: String,
        directoryUri: Uri,
        platformFolder: String? = null,
        taskId: String,
    ): Flow<DownloadState> = channelFlow {
        try {
            YtDlpEngine.ensureInitialized(context)
            val tempDir = tempDirFor(context, taskId).apply { mkdirs() }

            val request = YoutubeDLRequest(webpageUrl).apply {
                YtDlpParser.applySiteOptions(this, webpageUrl)
                if (formatId.isNotBlank() && formatId != "default") {
                    addOption("-f", formatId)
                }
                addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--continue")
                // yt-dlp 中断时默认擦除已下载分片，会让 --continue 形同虚设；
                // 保留分片才能在暂停/重启后真正续传（成功后整个临时目录会被删除）。
                addOption("--keep-fragments")
                addOption("--concurrent-fragments", "3")
                addOption("-o", File(tempDir, "video.%(ext)s").absolutePath)
            }

            send(DownloadState.Progress(-1, null, 0, 0))
            // 回调可能以相同百分比高频触发，去重后再上报，避免通知栏刷新风暴
            var lastPercent = Int.MIN_VALUE
            executeCancellable(request, taskId) { percent ->
                if (percent != lastPercent) {
                    lastPercent = percent
                    trySend(DownloadState.Progress(percent, null, 0, 0))
                }
            }

            val output = tempDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull(File::length)
                ?.takeIf { it.length() > 0 }
                ?: throw IOException(context.getString(R.string.error_ytdlp_no_output))

            val dir = SafDownloadTarget.resolveDirectory(context, directoryUri, platformFolder)
            val baseName = SafDownloadTarget.sanitizeBaseName(fileName)
            val ext = SafDownloadTarget.sanitizeExt(output.extension)
            val target = SafDownloadTarget.createFile(context, dir, baseName, ext)
            send(DownloadState.Progress(99, null, 0, output.length()))
            try {
                copyToTarget(output, target.uri)
            } catch (e: Throwable) {
                // 复制中断（含取消）时删除半成品目标文件；临时目录保留供续传
                runCatching { target.delete() }
                throw e
            }

            tempDir.deleteRecursively()
            send(DownloadState.Success(target.name ?: "$baseName.$ext", target.uri.toString()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            send(DownloadState.Error(friendlyMessage(e), retryable = isTransientFailure(e)))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * yt-dlp 的网络类报错值得自动重试；片源失效、格式不存在等确定性错误不重试。
     */
    private fun isTransientFailure(error: Throwable): Boolean {
        val message = error.message.orEmpty().lowercase()
        if (message.contains("http error 4") || message.contains("unavailable") ||
            message.contains("not found") || message.contains("requested format")
        ) {
            return false
        }
        return message.contains("timed out") || message.contains("timeout") ||
            message.contains("connection") || message.contains("temporary failure") ||
            message.contains("network") || message.contains("unable to download") ||
            message.contains("http error 5") || message.contains("read error")
    }

    /**
     * 阻塞执行 yt-dlp，并在协程被取消时销毁底层进程解除阻塞。
     * 进度回调在执行线程内联触发，转为非挂起的 [kotlinx.coroutines.channels.SendChannel.trySend]。
     */
    private suspend fun executeCancellable(
        request: YoutubeDLRequest,
        processId: String,
        onPercent: (Int) -> Unit,
    ) = coroutineScope {
        val canceller = launch {
            try {
                awaitCancellation()
            } finally {
                // 正常结束路径下进程已退出，销毁调用是无害的空操作
                runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
            }
        }
        try {
            YoutubeDL.getInstance().execute(request, processId) { progress, _, _ ->
                val percent = progress.toInt()
                onPercent(if (percent in 0..100) percent.coerceAtMost(99) else -1)
            }
        } finally {
            canceller.cancel()
        }
    }

    /** 将临时文件流式复制到 SAF 目标；本地复制耗时短，进度条保持 99% 直到完成。 */
    private fun copyToTarget(source: File, targetUri: Uri) {
        val outputStream = context.contentResolver.openOutputStream(targetUri)
            ?: throw IOException(context.getString(R.string.error_open_output))
        outputStream.use { os ->
            source.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    os.write(buffer, 0, read)
                    copied += read
                }
                os.flush()
                if (copied == 0L) {
                    throw IOException(context.getString(R.string.error_zero_written))
                }
            }
        }
    }

    private fun friendlyMessage(e: Exception): String {
        val message = e.message.orEmpty()
        // yt-dlp 的报错通常包含大段日志，只取以 ERROR 开头的关键行
        val errorLine = message.lineSequence()
            .map(String::trim)
            .lastOrNull { it.startsWith("ERROR", ignoreCase = true) }
        val summary = errorLine ?: message.lineSequence().firstOrNull { it.isNotBlank() }
        return context.getString(
            R.string.error_ytdlp_download,
            summary?.take(200) ?: context.getString(R.string.error_unknown),
        )
    }

    companion object {
        private const val TEMP_ROOT = "ytdlp-downloads"

        /** 任务专属的 yt-dlp 临时目录；删除任务时应一并清理。 */
        fun tempDirFor(context: Context, taskId: String): File =
            File(File(context.noBackupFilesDir, TEMP_ROOT), taskId)
    }
}
