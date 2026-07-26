package com.example.videodownload.data

import org.json.JSONObject

/**
 * 播放进度的 JSON 持久化（fileUri → 进度与更新时间）。
 * 只保留最近更新的若干条，避免删除视频后残留记录无限增长。
 */
object PlaybackPositionCodec {

    /** 最多保留的进度记录条数。 */
    const val MAX_ENTRIES = 100

    /** 播放到的位置与最后更新时间，后者用于裁剪时淘汰最旧记录。 */
    data class Entry(val positionMs: Long, val updatedAtMillis: Long)

    fun decode(json: String): Map<String, Entry> = runCatching {
        val root = JSONObject(json)
        buildMap {
            root.keys().forEach { key ->
                val item = root.optJSONObject(key) ?: return@forEach
                val position = item.optLong("position", 0)
                if (position > 0) {
                    put(key, Entry(position, item.optLong("updatedAt", 0)))
                }
            }
        }
    }.getOrDefault(emptyMap())

    fun encode(entries: Map<String, Entry>): String = JSONObject().apply {
        entries.forEach { (uri, entry) ->
            put(uri, JSONObject().apply {
                put("position", entry.positionMs)
                put("updatedAt", entry.updatedAtMillis)
            })
        }
    }.toString()

    /**
     * 写入一条进度并裁剪到 [MAX_ENTRIES]（淘汰 [Entry.updatedAtMillis] 最早的记录）。
     * [positionMs] 不为正时表示该视频已看完或回到开头，移除记录而非写入 0。
     */
    fun put(
        entries: Map<String, Entry>,
        fileUri: String,
        positionMs: Long,
        nowMillis: Long,
    ): Map<String, Entry> {
        val updated = entries.toMutableMap()
        if (positionMs <= 0) {
            updated.remove(fileUri)
            return updated
        }
        updated[fileUri] = Entry(positionMs, nowMillis)
        if (updated.size > MAX_ENTRIES) {
            updated.entries
                .sortedBy { it.value.updatedAtMillis }
                .take(updated.size - MAX_ENTRIES)
                .forEach { updated.remove(it.key) }
        }
        return updated
    }
}
