package com.example.videodownload

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.example.videodownload.navigation.AppNavigation
import com.example.videodownload.data.SettingsDataStore
import com.example.videodownload.ui.theme.VideoDownloadTheme
import com.example.videodownload.util.AppLanguage

class MainActivity : ComponentActivity() {
    private var attachedThemeMode = SettingsDataStore.THEME_SYSTEM
    // 跟随系统模式下的系统深色状态。configChanges="uiMode" 下 Activity 不重建，
    // isSystemInDarkTheme() 无法在后台切换后可靠刷新，改用可观测状态主动驱动 Compose 重组。
    private var systemDarkTheme by mutableStateOf(false)

    // 待处理的分享文本（ACTION_SEND）。消费后从 Activity intent 中移除，避免旋转/重建时重复解析。
    private var pendingSharedText by mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: Context) {
        val localizedContext = AppLanguage.wrapContext(newBase)
        attachedThemeMode = localizedContext.cachedThemeMode()
        systemDarkTheme = localizedContext.resources.configuration.usesNightMode()

        val themedContext = when (attachedThemeMode) {
            SettingsDataStore.THEME_LIGHT -> localizedContext.withNightMode(
                Configuration.UI_MODE_NIGHT_NO,
            )
            SettingsDataStore.THEME_DARK -> localizedContext.withNightMode(
                Configuration.UI_MODE_NIGHT_YES,
            )
            else -> localizedContext
        }
        super.attachBaseContext(themedContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val hasSelectedLanguage = AppLanguage.selectedLanguage(this) != null
        pendingSharedText = sharedTextFrom(intent)
        addOnNewIntentListener { newIntent ->
            setIntent(newIntent)
            sharedTextFrom(newIntent)?.let { pendingSharedText = it }
        }
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.decorView.isForceDarkAllowed = false
        }
        // 冷启动时 windowBackground 已由 values-night + attachBaseContext 的 withNightMode
        // 保证为正确颜色，无需 setApplicationNightMode；后者会让系统对 Light 主题做 forceDark
        // 反色，是「运行时切浅色变黑」的根因。

        val settingsDataStore = SettingsDataStore(applicationContext)

        setContent {
            val needsLanguageSelection = remember {
                !hasSelectedLanguage
            }
            val themeMode by settingsDataStore.themeMode.collectAsState(
                initial = attachedThemeMode,
            )
            LaunchedEffect(themeMode) {
                if (themeMode != attachedThemeMode) {
                    attachedThemeMode = themeMode
                    applicationContext.cacheThemeMode(themeMode)
                    // 不调用 setApplicationNightMode()/recreate()：
                    // Compose 主题与 updateWindowAppearance 已经能实时切换，
                    // 触发系统级 uiMode 变更或重建 Activity 都会在窗口空窗期出现黑屏闪烁。
                }
            }
            val isDarkTheme = when (themeMode) {
                SettingsDataStore.THEME_LIGHT -> false
                SettingsDataStore.THEME_DARK -> true
                else -> systemDarkTheme
            }
            SideEffect { updateWindowAppearance(isDarkTheme) }
            VideoDownloadTheme(darkTheme = isDarkTheme) {
                if (needsLanguageSelection) {
                    LanguageSelectionDialog(
                        onSelected = { language ->
                            AppLanguage.setLanguage(this@MainActivity, language)
                            recreate()
                        },
                    )
                } else {
                    AppNavigation(
                        sharedText = pendingSharedText,
                        onSharedTextConsumed = {
                            pendingSharedText = null
                            intent?.removeExtra(Intent.EXTRA_TEXT)
                        },
                    )
                }
            }
        }

    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 必须用系统传入的 newConfig：applicationContext 的 Configuration 不会随系统 uiMode
        // 实时刷新，跟随系统模式下会读不到最新深色状态。
        systemDarkTheme = newConfig.usesNightMode()
    }

    override fun onResume() {
        super.onResume()
        // 从系统设置返回 App 时补一次同步；此时 Activity 的 configuration 已是最新。
        systemDarkTheme = resources.configuration.usesNightMode()
    }

    /** 从 ACTION_SEND intent 中提取分享的文本；不是文本分享时返回 null。 */
    private fun sharedTextFrom(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_SEND && it.type?.startsWith("text/") == true }
            ?.getStringExtra(Intent.EXTRA_TEXT)
            ?.takeIf(String::isNotBlank)

    private fun updateWindowAppearance(isDarkTheme: Boolean) {
        val windowBackground = if (isDarkTheme) {
            ContextCompat.getColor(this, R.color.app_window_background_dark)
        } else {
            ContextCompat.getColor(this, R.color.app_window_background_light)
        }
        window.setBackgroundDrawable(windowBackground.toDrawable())
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDarkTheme
            isAppearanceLightNavigationBars = !isDarkTheme
        }
    }
}

private const val THEME_CACHE_NAME = "theme_cache"
private const val THEME_CACHE_KEY = "theme_mode"

private fun Context.cachedThemeMode(): String =
    getSharedPreferences(THEME_CACHE_NAME, Context.MODE_PRIVATE)
        .getString(THEME_CACHE_KEY, SettingsDataStore.THEME_SYSTEM)
        ?.takeIf {
            it == SettingsDataStore.THEME_SYSTEM ||
                it == SettingsDataStore.THEME_LIGHT ||
                it == SettingsDataStore.THEME_DARK
        }
        ?: SettingsDataStore.THEME_SYSTEM

private fun Context.cacheThemeMode(themeMode: String) {
    getSharedPreferences(THEME_CACHE_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(THEME_CACHE_KEY, themeMode)
        .apply()
}

private fun Context.withNightMode(nightMode: Int): Context {
    val configuration = Configuration(resources.configuration).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
    }
    return createConfigurationContext(configuration)
}

private fun Configuration.usesNightMode(): Boolean =
    uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

@Composable
private fun LanguageSelectionDialog(onSelected: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("选择语言 / Choose language") },
        text = { Text("请选择应用语言。You can change it later in Settings.") },
        confirmButton = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = { onSelected(AppLanguage.CHINESE) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("中文")
                }
                Button(
                    onClick = { onSelected(AppLanguage.ENGLISH) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("English")
                }
            }
        },
    )
}
