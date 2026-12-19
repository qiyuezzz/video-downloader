package com.example.videodownload.parser

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class YtDlpEngineTest {
    @Test
    fun extractsPythonAndRunsBundledYtDlp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val youtubeDL = YoutubeDL.getInstance()
        youtubeDL.init(context)

        // 使用新目录，确保每次测试都经过 ZIP 解压，即使应用已初始化过。
        val tempDir = Files.createTempDirectory(context.cacheDir.toPath(), "yt-dlp-test-").toFile()
        try {
            youtubeDL.initPython(context, File(tempDir, "python"))
            val request = YoutubeDLRequest(emptyList()).addOption("--version")
            val response = youtubeDL.execute(request, null, null)
            assertTrue(response.out.isNotBlank())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
