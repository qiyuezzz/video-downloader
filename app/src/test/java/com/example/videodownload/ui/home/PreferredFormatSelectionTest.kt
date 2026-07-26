package com.example.videodownload.ui.home

import com.example.videodownload.data.SettingsDataStore
import com.example.videodownload.data.model.VideoFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreferredFormatSelectionTest {

    private fun format(id: String, height: Int) = VideoFormat(
        formatId = id,
        quality = if (height > 0) "${height}p" else "Video",
        ext = "mp4",
        filesize = null,
        url = "https://example.com/$id",
        height = height,
    )

    @Test
    fun `最高画质取高度最大的格式`() {
        val formats = listOf(format("a", 480), format("b", 1080), format("c", 720))
        assertEquals(
            "b",
            selectPreferredFormat(formats, SettingsDataStore.QUALITY_BEST)?.formatId,
        )
    }

    @Test
    fun `720p 偏好命中不超过 720 的最高档`() {
        val formats = listOf(format("a", 1080), format("b", 720), format("c", 480))
        assertEquals(
            "b",
            selectPreferredFormat(formats, SettingsDataStore.QUALITY_720P)?.formatId,
        )
        val withoutExact = listOf(format("a", 1080), format("c", 480))
        assertEquals(
            "c",
            selectPreferredFormat(withoutExact, SettingsDataStore.QUALITY_720P)?.formatId,
        )
    }

    @Test
    fun `偏好之下无档位时取更高档中的最低档`() {
        val formats = listOf(format("a", 1080), format("b", 720))
        assertEquals(
            "b",
            selectPreferredFormat(formats, SettingsDataStore.QUALITY_480P)?.formatId,
        )
    }

    @Test
    fun `高度全部未知时回退第一个格式`() {
        val formats = listOf(format("a", 0), format("b", 0))
        assertEquals(
            "a",
            selectPreferredFormat(formats, SettingsDataStore.QUALITY_720P)?.formatId,
        )
        assertEquals(
            "a",
            selectPreferredFormat(formats, SettingsDataStore.QUALITY_BEST)?.formatId,
        )
    }

    @Test
    fun `空列表返回 null`() {
        assertNull(selectPreferredFormat(emptyList(), SettingsDataStore.QUALITY_BEST))
    }
}
