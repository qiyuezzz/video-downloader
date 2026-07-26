package com.example.videodownload.util

import java.util.Locale

/** 文件大小格式化工具。 */
object ByteFormatter {

    /** 将字节数格式化为可读字符串（如 `512 B`、`1.5 MB`）；非正数返回 "--"。 */
    fun format(bytes: Long): String {
        if (bytes <= 0) return "--"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (unit == 0) {
            "${value.toLong()} ${units[unit]}"
        } else {
            String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
        }
    }
}
