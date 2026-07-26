package com.example.videodownload.ui.home

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.example.videodownload.R
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.net.toUri

import android.content.res.Configuration
import android.content.res.Resources
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** 可选倍速档位。 */
private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 手势调节的浮层提示类型。 */
private enum class GestureIndicator { NONE, BRIGHTNESS, VOLUME }

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    uriString: String,
    title: String,
    onNavigateBack: () -> Unit,
    viewModel: HomeViewModel? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uri = remember(uriString) { uriString.toUri() }
    val activity = remember(context) { context.findActivity() }
    // Activity 的 Context 经 createConfigurationContext 包装（用于主题与语言），其 Configuration
    // 是固定快照，不随旋转刷新，因此不能用 LocalConfiguration 判断方向。初值取自系统全局资源，
    // 之后方向完全由本页的 requestedOrientation 决定，用本地状态跟踪即可。
    var isLandscape by rememberSaveable {
        mutableStateOf(
            Resources.getSystem().configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        )
    }

    // 持有 PlayerView 的弱引用，退出时直接操作 View 层避免控制条残留
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var playbackSpeed by rememberSaveable { mutableFloatStateOf(1f) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    // 上次播放位置：读取完成前不启动播放，避免先从 0 播一小段再跳转
    var resumePositionMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(uriString) {
        resumePositionMs = viewModel?.playbackPosition(uriString) ?: 0L
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    // 位置就绪后再 seek 并开播
    LaunchedEffect(resumePositionMs) {
        val position = resumePositionMs ?: return@LaunchedEffect
        if (position > 0) exoPlayer.seekTo(position)
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
    }

    /** 记录当前进度；接近片尾时清除记录，下次从头播放。 */
    fun persistPosition() {
        val duration = exoPlayer.duration
        val position = exoPlayer.currentPosition
        val finished = duration > 0 && position >= duration - PLAYBACK_FINISH_THRESHOLD_MS
        viewModel?.savePlaybackPosition(uriString, if (finished) 0 else position)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                persistPosition()
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            persistPosition()
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.stop()
            exoPlayer.release()
        }
    }

    // 退出时恢复竖屏与系统亮度，避免影响其他页面
    DisposableEffect(activity) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.attributes = activity?.window?.attributes?.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    fun exit() {
        playerViewRef?.visibility = View.GONE
        onNavigateBack()
    }

    BackHandler {
        // 横屏时返回键先转回竖屏，符合常见播放器习惯
        if (isLandscape) {
            isLandscape = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            exit()
        }
    }

    // ==================== 手势调节 ====================
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val maxVolume = remember(audioManager) {
        audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
    }
    var indicator by remember { mutableStateOf(GestureIndicator.NONE) }
    var indicatorValue by remember { mutableFloatStateOf(0f) }
    var brightness by remember {
        val current = activity?.window?.attributes?.screenBrightness ?: -1f
        mutableFloatStateOf(if (current >= 0f) current else 0.5f)
    }

    // 手势结束一段时间后自动隐藏提示
    LaunchedEffect(indicator, indicatorValue) {
        if (indicator != GestureIndicator.NONE) {
            delay(800)
            indicator = GestureIndicator.NONE
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(maxVolume) {
                val halfWidth = size.width / 2f
                var isLeftSide = false
                detectVerticalDragGestures(
                    onDragStart = { offset -> isLeftSide = offset.x < halfWidth },
                ) { change, dragAmount ->
                    change.consume()
                    // 向上滑增大，一屏高度对应满量程
                    val delta = -dragAmount / size.height
                    if (isLeftSide) {
                        brightness = (brightness + delta).coerceIn(0.01f, 1f)
                        activity?.window?.attributes = activity?.window?.attributes?.apply {
                            screenBrightness = brightness
                        }
                        indicatorValue = brightness
                        indicator = GestureIndicator.BRIGHTNESS
                    } else if (audioManager != null) {
                        val currentVolume =
                            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                        val target = (currentVolume / maxVolume + delta).coerceIn(0f, 1f)
                        val steps = (target * maxVolume).roundToInt()
                        if (steps != currentVolume.roundToInt()) {
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, steps, 0)
                        }
                        indicatorValue = target
                        indicator = GestureIndicator.VOLUME
                    }
                }
            }
    ) {
        AndroidView(
            factory = { ctx ->
                val parent = FrameLayout(ctx)
                val view = LayoutInflater.from(ctx)
                    .inflate(R.layout.texture_video_view, parent, false) as PlayerView
                view.apply {
                    player = exoPlayer
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                }.also { playerViewRef = it }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = {
                it.player = null
                playerViewRef = null
            }
        )

        // 顶层覆盖层：返回、标题、倍速与横竖屏切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .align(Alignment.TopStart),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = ::exit,
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.5f))
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = Color.White,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))

            Box {
                TextButton(
                    onClick = { showSpeedMenu = true },
                    colors = ButtonDefaults.textButtonColors(containerColor = Color.Black.copy(alpha = 0.5f)),
                ) {
                    Icon(
                        Icons.Filled.Speed,
                        contentDescription = stringResource(R.string.player_speed),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = formatSpeed(playbackSpeed),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                DropdownMenu(
                    expanded = showSpeedMenu,
                    onDismissRequest = { showSpeedMenu = false },
                ) {
                    SPEED_OPTIONS.forEach { speed ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    formatSpeed(speed),
                                    fontWeight = if (speed == playbackSpeed) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                playbackSpeed = speed
                                showSpeedMenu = false
                            },
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    isLandscape = !isLandscape
                    activity?.requestedOrientation = if (isLandscape) {
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                },
                colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.5f))
            ) {
                Icon(
                    Icons.Filled.ScreenRotation,
                    contentDescription = stringResource(
                        if (isLandscape) R.string.player_portrait else R.string.player_landscape
                    ),
                    tint = Color.White,
                )
            }
        }

        if (indicator != GestureIndicator.NONE) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(12.dp),
                color = Color.Black.copy(alpha = 0.7f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (indicator == GestureIndicator.BRIGHTNESS) {
                            Icons.Filled.Brightness6
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "${(indicatorValue * 100).roundToInt()}%",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** 倍速展示：整数倍速省略小数（1x、2x），其余保留一位（1.5x）。 */
private fun formatSpeed(speed: Float): String =
    if (abs(speed - speed.roundToInt()) < 0.01f) "${speed.roundToInt()}x" else "${speed}x"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** 距片尾小于该值时视为已看完，不再记录续播位置。 */
private const val PLAYBACK_FINISH_THRESHOLD_MS = 5_000L
