package com.example.videodownload.ui.home

import com.example.videodownload.data.SettingsDataStore
import com.example.videodownload.data.model.DownloadHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFilterSortTest {

    private fun item(
        id: String,
        title: String = "视频",
        fileName: String = "video.mp4",
        timestamp: Long = 0,
        sizeBytes: Long = 0,
        durationMillis: Long? = null,
    ) = DownloadHistoryItem(
        id = id,
        title = title,
        thumbnailUrl = null,
        fileName = fileName,
        fileUri = "content://dir/$id",
        videoUrl = "",
        webpageUrl = "",
        timestamp = timestamp,
        durationMillis = durationMillis,
        fileSizeBytes = sizeBytes,
    )

    @Test
    fun `空关键词匹配全部`() {
        assertTrue(matchesQuery(item("a"), ""))
        assertTrue(matchesQuery(item("a"), "   "))
    }

    @Test
    fun `关键词匹配标题或文件名且忽略大小写`() {
        val target = item("a", title = "旅行 Vlog", fileName = "Travel_2026.mp4")

        assertTrue(matchesQuery(target, "vlog"))
        assertTrue(matchesQuery(target, "旅行"))
        assertTrue(matchesQuery(target, "TRAVEL"))
        assertFalse(matchesQuery(target, "美食"))
    }

    @Test
    fun `按大小排序为降序`() {
        val items = listOf(
            item("small", sizeBytes = 100),
            item("large", sizeBytes = 900),
            item("mid", sizeBytes = 500),
        )

        val sorted = items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_SIZE))

        assertEquals(listOf("large", "mid", "small"), sorted.map { it.id })
    }

    @Test
    fun `按时长排序时未知时长排在最后`() {
        val items = listOf(
            item("unknown", durationMillis = null),
            item("short", durationMillis = 30_000),
            item("long", durationMillis = 600_000),
        )

        val sorted = items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_DURATION))

        assertEquals(listOf("long", "short", "unknown"), sorted.map { it.id })
    }

    @Test
    fun `按名称排序忽略大小写升序`() {
        val items = listOf(
            item("b", title = "banana"),
            item("a", title = "Apple"),
            item("c", title = "cherry"),
        )

        val sorted = items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_NAME))

        assertEquals(listOf("a", "b", "c"), sorted.map { it.id })
    }

    @Test
    fun `默认按下载时间倒序`() {
        val items = listOf(
            item("old", timestamp = 100),
            item("new", timestamp = 300),
            item("mid", timestamp = 200),
        )

        val sorted = items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_TIME))

        assertEquals(listOf("new", "mid", "old"), sorted.map { it.id })
    }
}
