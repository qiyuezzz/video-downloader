package com.example.videodownload.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPositionCodecTest {

    @Test
    fun `进度编解码对称`() {
        val entries = mapOf(
            "content://a" to PlaybackPositionCodec.Entry(12_000L, 1_700_000_000_000L),
            "content://b" to PlaybackPositionCodec.Entry(5_500L, 1_700_000_001_000L),
        )

        val decoded = PlaybackPositionCodec.decode(PlaybackPositionCodec.encode(entries))

        assertEquals(entries, decoded)
    }

    @Test
    fun `非法 JSON 解码为空表而非崩溃`() {
        assertTrue(PlaybackPositionCodec.decode("not json").isEmpty())
        assertTrue(PlaybackPositionCodec.decode("").isEmpty())
    }

    @Test
    fun `位置为 0 或负数时移除记录`() {
        val entries = mapOf("content://a" to PlaybackPositionCodec.Entry(9_000L, 1L))

        assertNull(PlaybackPositionCodec.put(entries, "content://a", 0, 2L)["content://a"])
        assertNull(PlaybackPositionCodec.put(entries, "content://a", -1, 2L)["content://a"])
    }

    @Test
    fun `超出上限时淘汰最早更新的记录`() {
        val entries = buildMap {
            repeat(PlaybackPositionCodec.MAX_ENTRIES) { index ->
                put("content://$index", PlaybackPositionCodec.Entry(1_000L, index.toLong()))
            }
        }

        val updated = PlaybackPositionCodec.put(entries, "content://new", 2_000L, 9_999L)

        assertEquals(PlaybackPositionCodec.MAX_ENTRIES, updated.size)
        // 最早的一条（updatedAt = 0）被淘汰，新记录保留
        assertFalse(updated.containsKey("content://0"))
        assertEquals(2_000L, updated["content://new"]?.positionMs)
    }

    @Test
    fun `更新已有记录不会增加条目数`() {
        val entries = mapOf("content://a" to PlaybackPositionCodec.Entry(1_000L, 1L))

        val updated = PlaybackPositionCodec.put(entries, "content://a", 7_000L, 2L)

        assertEquals(1, updated.size)
        assertEquals(7_000L, updated["content://a"]?.positionMs)
    }
}
