package com.example.videodownload.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os

/** SAF 保存目录的存储空间探测。 */
object StorageSpace {

    /**
     * 返回目录所在存储卷的可用字节数。
     * Provider 不支持打开目录文件描述符（如部分云端目录）时返回 null，调用方应视为"无法判断"。
     */
    fun availableBytes(context: Context, treeUri: Uri): Long? = runCatching {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        context.contentResolver.openFileDescriptor(docUri, "r")?.use { pfd ->
            val stat = Os.fstatvfs(pfd.fileDescriptor)
            stat.f_bavail * stat.f_bsize
        }
    }.getOrNull()
}
