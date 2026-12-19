package com.example.videodownload.parser

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitterApiParserTest {
    @Test
    fun `从 X 链接提取真实用户名和推文 ID`() {
        assertEquals(
            TwitterApiParser.TweetReference("OpenAI", "2074389609409318985"),
            TwitterApiParser.extractTweetReference(
                "https://x.com/OpenAI/status/2074389609409318985?s=20"
            ),
        )
    }

    @Test
    fun `支持 Twitter 移动端链接`() {
        val parser = TwitterApiParser()
        assertTrue(parser.supports("https://mobile.twitter.com/example/status/123456"))
    }

    @Test
    fun `支持无用户名链接并拒绝伪造域名`() {
        val parser = TwitterApiParser()
        assertFalse(parser.supports("https://evil.example/?next=x.com/user/status/123"))
        assertTrue(parser.supports("https://x.com/i/status/123"))
        assertEquals(
            TwitterApiParser.TweetReference(null, "123"),
            TwitterApiParser.extractTweetReference("https://x.com/i/status/123"),
        )
    }

    @Test
    fun `Fx 查不到推文时用 API 请求从 Vx 解析视频`() = runBlocking {
        val videoUrl = "https://video.example.com/clip.mp4"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val code = when {
                request.method == "HEAD" -> 200
                request.url.host != "api.vxtwitter.com" -> 404
                request.header("User-Agent") != null -> 403
                else -> 200
            }
            val body = if (code == 200 && request.method == "GET") {
                """{"media_extended":[{"type":"video","url":"$videoUrl"}]}"""
            } else {
                ""
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("测试响应")
                .header("Content-Type", "application/json")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()

        val videoInfo = TwitterApiParser(client).parse("https://x.com/example/status/123456")

        assertEquals(videoUrl, videoInfo?.formats?.single()?.url)
    }
}
