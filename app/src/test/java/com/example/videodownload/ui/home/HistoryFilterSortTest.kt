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
    fun `按大小排序支持升降序`() {
        val items = listOf(
            item("small", sizeBytes = 100),
            item("large", sizeBytes = 900),
            item("mid", sizeBytes = 500),
        )

        assertEquals(
            listOf("large", "mid", "small"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_SIZE, true))
                .map { it.id },
        )
        assertEquals(
            listOf("small", "mid", "large"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_SIZE, false))
                .map { it.id },
        )
    }

    @Test
    fun `按时长降序时未知时长排在最后，升序时排在最前`() {
        val items = listOf(
            item("unknown", durationMillis = null),
            item("short", durationMillis = 30_000),
            item("long", durationMillis = 600_000),
        )

        assertEquals(
            listOf("long", "short", "unknown"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_DURATION, true))
                .map { it.id },
        )
        assertEquals(
            listOf("unknown", "short", "long"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_DURATION, false))
                .map { it.id },
        )
    }

    @Test
    fun `按名称排序忽略大小写且支持升降序`() {
        val items = listOf(
            item("b", title = "banana"),
            item("a", title = "Apple"),
            item("c", title = "cherry"),
        )

        assertEquals(
            listOf("a", "b", "c"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_NAME, false))
                .map { it.id },
        )
        assertEquals(
            listOf("c", "b", "a"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_NAME, true))
                .map { it.id },
        )
    }

    @Test
    fun `按下载时间支持升降序`() {
        val items = listOf(
            item("old", timestamp = 100),
            item("new", timestamp = 300),
            item("mid", timestamp = 200),
        )

        assertEquals(
            listOf("new", "mid", "old"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_TIME, true))
                .map { it.id },
        )
        assertEquals(
            listOf("old", "mid", "new"),
            items.sortedWith(historyComparator(SettingsDataStore.HISTORY_SORT_TIME, false))
                .map { it.id },
        )
    }

    @Test
    fun `名称排序的自然默认方向为升序，其余为降序`() {
        assertFalse(SettingsDataStore.defaultDescending(SettingsDataStore.HISTORY_SORT_NAME))
        assertTrue(SettingsDataStore.defaultDescending(SettingsDataStore.HISTORY_SORT_TIME))
        assertTrue(SettingsDataStore.defaultDescending(SettingsDataStore.HISTORY_SORT_SIZE))
        assertTrue(SettingsDataStore.defaultDescending(SettingsDataStore.HISTORY_SORT_DURATION))
    }
}
