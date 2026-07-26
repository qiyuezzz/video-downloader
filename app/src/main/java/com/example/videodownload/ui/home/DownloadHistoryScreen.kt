package com.example.videodownload.ui.home

import com.example.videodownload.data.model.DownloadHistoryItem
import com.example.videodownload.data.SettingsDataStore
import com.example.videodownload.util.ByteFormatter
import com.example.videodownload.util.DurationFormatter
import com.example.videodownload.util.VideoPlatform

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.*
import com.example.videodownload.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadHistoryScreen(
    viewModel: HomeViewModel,
    onPlayVideo: (String, String) -> Unit
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val layoutMode by viewModel.historyLayout.collectAsStateWithLifecycle()
    val showTitle by viewModel.historyShowTitle.collectAsStateWithLifecycle()
    val sortMode by viewModel.historySort.collectAsStateWithLifecycle()
    val sortDescending by viewModel.historySortDescending.collectAsStateWithLifecycle()
    val query by viewModel.historyQuery.collectAsStateWithLifecycle()
    val platformCounts = remember(history) {
        history.groupingBy(::historyPlatform).eachCount()
    }
    val platformFilters = remember(history, platformCounts) {
        listOf(ALL_PLATFORM to history.size) + PLATFORM_ORDER.mapNotNull { platform ->
            platformCounts[platform]?.let { platform to it }
        }
    }
    var selectedPlatform by rememberSaveable { mutableStateOf(ALL_PLATFORM) }
    LaunchedEffect(platformFilters) {
        if (platformFilters.none { it.first == selectedPlatform }) selectedPlatform = ALL_PLATFORM
    }
    val filteredHistory = remember(history, selectedPlatform, query, sortMode, sortDescending) {
        history
            .filter { selectedPlatform == ALL_PLATFORM || historyPlatform(it) == selectedPlatform }
            .filter { matchesQuery(it, query) }
            .sortedWith(historyComparator(sortMode, sortDescending))
    }
    val context = LocalContext.current

    var isEditMode by remember { mutableStateOf(false) }
    val selectedItems = remember { mutableStateListOf<String>() }

    var showDeleteDialog by remember { mutableStateOf(false) }
    var deletePhysicalFile by remember { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    // 长按卡片弹出的更多操作（分享 / 重命名）
    var actionTarget by remember { mutableStateOf<DownloadHistoryItem?>(null) }
    var renameTarget by remember { mutableStateOf<DownloadHistoryItem?>(null) }

    fun toggleSelection(id: String) {
        if (id in selectedItems) selectedItems.remove(id) else selectedItems.add(id)
    }

    actionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    target.title,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column {
                    TextButton(
                        onClick = {
                            actionTarget = null
                            checkFileAndRun(context, target.fileUri) { shareVideo(context, target) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.history_share),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    TextButton(
                        onClick = {
                            renameTarget = target
                            actionTarget = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.history_rename),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    renameTarget?.let { target ->
        // 资源需在 Composable 作用域内取值，回调触发时已脱离该作用域
        val renameFailedMessage = stringResource(R.string.history_rename_failed)
        RenameDialog(
            item = target,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                viewModel.renameHistoryItem(target.id, newName) { success ->
                    if (!success) {
                        Toast.makeText(context, renameFailedMessage, Toast.LENGTH_SHORT).show()
                    }
                }
                renameTarget = null
            },
        )
    }

    if (showDeleteDialog) {
        NovaDeleteDialog(
            title = stringResource(R.string.history_delete_title),
            content = stringResource(R.string.history_delete_message, selectedItems.size),
            onDismiss = { showDeleteDialog = false },
            onConfirm = {
                viewModel.removeHistoryItems(selectedItems.toList(), deletePhysicalFile)
                selectedItems.clear()
                isEditMode = false
                showDeleteDialog = false
            },
            showPhysicalDeleteOption = true,
            isPhysicalDeleteChecked = deletePhysicalFile,
            onPhysicalDeleteToggle = { deletePhysicalFile = it }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (isEditMode) {
                                stringResource(R.string.common_selected_count, selectedItems.size)
                            } else {
                                stringResource(R.string.history_title)
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        if (!isEditMode) {
                            Text(
                                when {
                                    history.isEmpty() -> stringResource(R.string.history_empty_hint)
                                    selectedPlatform == ALL_PLATFORM -> stringResource(R.string.history_total, history.size)
                                    else -> stringResource(
                                        R.string.history_platform_total,
                                        platformDisplayName(selectedPlatform),
                                        filteredHistory.size,
                                    )
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (history.isNotEmpty()) {
                        if (isEditMode) {
                            FilledTonalIconButton(onClick = {
                                val visibleIds = filteredHistory.map { it.id }
                                if (visibleIds.all { it in selectedItems }) {
                                    selectedItems.removeAll(visibleIds.toSet())
                                } else {
                                    selectedItems.addAll(visibleIds.filter { it !in selectedItems })
                                }
                            }) {
                                Icon(Icons.Filled.SelectAll, contentDescription = stringResource(R.string.common_select_all))
                            }
                            FilledTonalIconButton(
                                onClick = { if (selectedItems.isNotEmpty()) showDeleteDialog = true },
                                enabled = selectedItems.isNotEmpty()
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(R.string.history_delete_selected),
                                    tint = if (selectedItems.isNotEmpty())
                                        MaterialTheme.colorScheme.error
                                    else
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                )
                            }
                            TextButton(onClick = {
                                isEditMode = false
                                selectedItems.clear()
                            }) {
                                Text(
                                    stringResource(R.string.common_cancel),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            IconButton(onClick = {
                                showSearch = !showSearch
                                if (!showSearch) viewModel.setHistoryQuery("")
                            }) {
                                Icon(
                                    if (showSearch) Icons.Filled.SearchOff else Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.history_search),
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = stringResource(R.string.history_sort),
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
                                ) {
                                    SORT_OPTIONS.forEach { (mode, labelRes) ->
                                        val active = mode == sortMode
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(labelRes),
                                                    fontWeight = if (active) {
                                                        FontWeight.Bold
                                                    } else {
                                                        FontWeight.Normal
                                                    },
                                                )
                                            },
                                            leadingIcon = if (active) {
                                                {
                                                    Icon(
                                                        Icons.Filled.Check,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            } else null,
                                            // 当前排序项显示方向箭头，再次点击即可翻转升降序
                                            trailingIcon = if (active) {
                                                {
                                                    Icon(
                                                        if (sortDescending) {
                                                            Icons.Filled.ArrowDownward
                                                        } else {
                                                            Icons.Filled.ArrowUpward
                                                        },
                                                        contentDescription = stringResource(
                                                            if (sortDescending) {
                                                                R.string.history_sort_descending
                                                            } else {
                                                                R.string.history_sort_ascending
                                                            }
                                                        ),
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                viewModel.setHistorySort(mode)
                                                showSortMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                            // 列表模式下隐藏标题会让单条视频占满屏宽，体验差，故禁用
                            val titleToggleEnabled = layoutMode != SettingsDataStore.HISTORY_LAYOUT_LIST
                            IconButton(
                                onClick = { viewModel.setHistoryShowTitle(!showTitle) },
                                enabled = titleToggleEnabled,
                            ) {
                                Icon(
                                    imageVector = if (showTitle) {
                                        Icons.Outlined.Title
                                    } else {
                                        Icons.Outlined.HideSource
                                    },
                                    contentDescription = stringResource(
                                        if (titleToggleEnabled) {
                                            if (showTitle) R.string.history_hide_title
                                            else R.string.history_show_title
                                        } else {
                                            R.string.history_title_toggle_disabled
                                        }
                                    ),
                                    tint = if (!titleToggleEnabled) {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                    } else if (showTitle) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            IconButton(onClick = {
                                viewModel.setHistoryLayout(nextHistoryLayout(layoutMode))
                            }) {
                                Icon(
                                    imageVector = when (layoutMode) {
                                        SettingsDataStore.HISTORY_LAYOUT_LIST -> Icons.Filled.GridView
                                        SettingsDataStore.HISTORY_LAYOUT_GRID -> Icons.Filled.ViewModule
                                        else -> Icons.AutoMirrored.Filled.ViewList
                                    },
                                    contentDescription = when (layoutMode) {
                                        SettingsDataStore.HISTORY_LAYOUT_LIST -> stringResource(R.string.history_switch_two_columns)
                                        SettingsDataStore.HISTORY_LAYOUT_GRID -> stringResource(R.string.history_switch_three_columns)
                                        else -> stringResource(R.string.history_switch_list)
                                    },
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            IconButton(onClick = { isEditMode = true }) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.common_edit),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
        ) {
            if (history.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                modifier = Modifier
                                    .size(88.dp),
                                shape = RoundedCornerShape(28.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.VideoLibrary,
                                        contentDescription = null,
                                        modifier = Modifier.size(38.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(20.dp))
                            Text(
                                text = stringResource(R.string.history_no_content),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.history_no_content_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (showSearch) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = viewModel::setHistoryQuery,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp),
                                placeholder = { Text(stringResource(R.string.history_search_hint)) },
                                leadingIcon = {
                                    Icon(Icons.Filled.Search, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (query.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.setHistoryQuery("") }) {
                                            Icon(Icons.Filled.Close, contentDescription = null)
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                            )
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(platformFilters, key = { it.first }) { (platform, count) ->
                                FilterChip(
                                    selected = selectedPlatform == platform,
                                    onClick = { selectedPlatform = platform },
                                    label = { Text("${platformDisplayName(platform)} · $count") },
                                    leadingIcon = if (selectedPlatform == platform) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else null,
                                )
                            }
                        }
                        if (filteredHistory.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Outlined.SearchOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(44.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = stringResource(R.string.history_search_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else if (layoutMode != SettingsDataStore.HISTORY_LAYOUT_LIST) {
                            val compact = layoutMode == SettingsDataStore.HISTORY_LAYOUT_COMPACT_GRID
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(if (compact) 3 else 2),
                                modifier = Modifier.weight(1f),
                                contentPadding = if (compact) {
                                    PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                } else {
                                    HISTORY_CONTENT_PADDING
                                },
                                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
                                verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
                            ) {
                                items(filteredHistory.size, key = { filteredHistory[it].id }) { index ->
                                    val item = filteredHistory[index]
                                    NovaHistoryGridCard(
                                        item = item,
                                        compact = compact,
                                        isEditMode = isEditMode,
                                        isSelected = selectedItems.contains(item.id),
                                        showTitle = showTitle,
                                        onClick = {
                                            if (isEditMode) {
                                                toggleSelection(item.id)
                                            } else {
                                                checkFileAndRun(context, item.fileUri) {
                                                    onPlayVideo(item.fileUri, item.title)
                                                }
                                            }
                                        },
                                        onLongClick = { if (!isEditMode) actionTarget = item },
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = HISTORY_CONTENT_PADDING,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(filteredHistory, key = { it.id }) { item ->
                                    NovaHistoryCard(
                                        item = item,
                                        isEditMode = isEditMode,
                                        isSelected = selectedItems.contains(item.id),
                                        onClick = {
                                            if (isEditMode) {
                                                toggleSelection(item.id)
                                            } else {
                                                checkFileAndRun(context, item.fileUri) {
                                                    onPlayVideo(item.fileUri, item.title)
                                                }
                                            }
                                        },
                                        onLongClick = { if (!isEditMode) actionTarget = item },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

/** 重命名对话框；输入框预填不含扩展名的当前标题，扩展名由 ViewModel 保留。 */
@Composable
private fun RenameDialog(
    item: DownloadHistoryItem,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(item.id) {
        mutableStateOf(item.fileName.substringBeforeLast('.').ifBlank { item.title })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                stringResource(R.string.history_rename),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.common_cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NovaHistoryGridCard(
    item: DownloadHistoryItem,
    compact: Boolean,
    isEditMode: Boolean,
    isSelected: Boolean,
    showTitle: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    Surface(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(if (compact) 14.dp else 20.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                // 显示标题时固定最小高度避免同行卡片参差；
                // 隐藏标题时移除约束，缩略图按 16:9 紧凑排列，类似相册。
                .then(
                    if (showTitle) {
                        Modifier.heightIn(min = if (compact) 150.dp else 188.dp)
                    } else {
                        Modifier
                    }
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                historyPreviewModel(item)?.let { thumbnail ->
                    AsyncImage(
                        model = thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.45f)) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .padding(if (compact) 4.dp else 6.dp)
                            .size(if (compact) 14.dp else 18.dp),
                    )
                }
                item.durationMillis?.let { duration ->
                    val text = DurationFormatter.format(duration) ?: return@let
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.6f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp),
                    ) {
                        Text(
                            text = text,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
                if (isEditMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = null,
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary,
                            uncheckedColor = Color.White,
                            checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
            if (showTitle) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(if (compact) 8.dp else 12.dp),
                ) {
                    Text(
                        text = item.title,
                        style = if (compact) {
                            MaterialTheme.typography.bodySmall
                        } else {
                            MaterialTheme.typography.titleSmall
                        },
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = remember(item.timestamp) { formatDate(item.timestamp) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NovaHistoryCard(
    item: DownloadHistoryItem,
    isEditMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val cardPadding by animateDpAsState(if (isSelected) 4.dp else 0.dp, label = "Padding")
    val borderColor by animateColorAsState(
        if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
        else Color.Transparent,
        label = "BorderColor"
    )
    val containerColor by animateColorAsState(
        if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        else MaterialTheme.colorScheme.surface,
        label = "Color"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(cardPadding)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = BorderStroke(
            1.dp,
            if (isEditMode) borderColor else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isEditMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        checkmarkColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            // 媒体预览：列表模式始终显示标题，缩略图保持固定尺寸
            Box(
                modifier = Modifier
                    .size(width = 120.dp, height = 68.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                historyPreviewModel(item)?.let { thumbnail ->
                    AsyncImage(
                        model = thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.Black.copy(alpha = 0.4f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                item.durationMillis?.let { duration ->
                    val text = DurationFormatter.format(duration) ?: return@let
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.6f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp),
                    ) {
                        Text(
                            text = text,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = remember(item.timestamp, item.fileSizeBytes) {
                        val date = formatDate(item.timestamp)
                        if (item.fileSizeBytes > 0) {
                            "$date · ${ByteFormatter.format(item.fileSizeBytes)}"
                        } else {
                            date
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
        }
    }
}

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

/** 搜索匹配：标题或文件名包含关键词（忽略大小写）。空关键词匹配全部。 */
internal fun matchesQuery(item: DownloadHistoryItem, query: String): Boolean {
    val keyword = query.trim()
    if (keyword.isEmpty()) return true
    return item.title.contains(keyword, ignoreCase = true) ||
        item.fileName.contains(keyword, ignoreCase = true)
}

/**
 * 排序规则。[descending] 为 true 时取反：大小/时长/时间从大到小，名称从 Z 到 A。
 * 未知的大小与时长按 0 参与比较，因此降序时排在末尾。
 */
internal fun historyComparator(
    sortMode: Int,
    descending: Boolean,
): Comparator<DownloadHistoryItem> {
    val ascending: Comparator<DownloadHistoryItem> = when (sortMode) {
        SettingsDataStore.HISTORY_SORT_SIZE ->
            compareBy { it.fileSizeBytes }
        SettingsDataStore.HISTORY_SORT_DURATION ->
            compareBy { it.durationMillis ?: 0L }
        SettingsDataStore.HISTORY_SORT_NAME ->
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        else -> compareBy { it.timestamp }
    }
    return if (descending) ascending.reversed() else ascending
}

/** 通过系统分享面板发送本地视频文件。 */
private fun shareVideo(context: Context, item: DownloadHistoryItem) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, item.fileUri.toUri())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, context.getString(R.string.history_share))
        )
    }.onFailure {
        Toast.makeText(
            context,
            context.getString(R.string.history_operation_failed, it.message.orEmpty()),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private fun historyPlatform(item: DownloadHistoryItem): String =
    item.platform.ifBlank { VideoPlatform.folderName(item.webpageUrl) }

/** 网络封面不可用时让 Coil 从本地视频 URI 解码首帧。 */
internal fun historyPreviewModel(item: DownloadHistoryItem): String? =
    item.thumbnailUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
        ?: item.fileUri.takeIf(String::isNotBlank)

private const val ALL_PLATFORM = "__all__"
private val PLATFORM_ORDER = listOf("Bilibili", "X", "Instagram", "YouTube", "其他")

private val SORT_OPTIONS = listOf(
    SettingsDataStore.HISTORY_SORT_TIME to R.string.history_sort_time,
    SettingsDataStore.HISTORY_SORT_SIZE to R.string.history_sort_size,
    SettingsDataStore.HISTORY_SORT_DURATION to R.string.history_sort_duration,
    SettingsDataStore.HISTORY_SORT_NAME to R.string.history_sort_name,
)

@Composable
private fun platformDisplayName(platform: String): String = when (platform) {
    ALL_PLATFORM -> stringResource(R.string.history_all)
    "其他" -> stringResource(R.string.history_other)
    else -> platform
}

internal fun nextHistoryLayout(current: Int): Int = when (current) {
    SettingsDataStore.HISTORY_LAYOUT_LIST -> SettingsDataStore.HISTORY_LAYOUT_GRID
    SettingsDataStore.HISTORY_LAYOUT_GRID -> SettingsDataStore.HISTORY_LAYOUT_COMPACT_GRID
    else -> SettingsDataStore.HISTORY_LAYOUT_LIST
}

private val HISTORY_CONTENT_PADDING = PaddingValues(
    start = 20.dp,
    top = 4.dp,
    end = 20.dp,
    bottom = 20.dp,
)
