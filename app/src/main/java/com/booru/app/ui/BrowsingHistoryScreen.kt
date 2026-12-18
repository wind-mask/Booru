@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.booru.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.booru.app.GalleryViewModel
import com.booru.app.RemoteMedia
import com.booru.app.data.AppLanguage
import com.booru.app.data.Strings
import com.booru.app.data.db.HistoryEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

fun browsingHistoryTitle(lang: AppLanguage): String = Strings.tr(
    lang,
    "Browsing history",
    "История просмотров",
    "閲覧履歴",
    "浏览历史",
    "검색 및 보기 기록",
    "سجل التصفح"
)

internal enum class HistoryTimeBucket {
    TODAY,
    YESTERDAY,
    LAST_7_DAYS,
    EARLIER
}

/** 根据时间戳划分浏览历史所属的时间段分组 */
internal fun classifyHistoryBucket(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): HistoryTimeBucket {
    val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val date = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
    return when {
        !date.isBefore(today) -> HistoryTimeBucket.TODAY
        date == today.minusDays(1) -> HistoryTimeBucket.YESTERDAY
        !date.isBefore(today.minusDays(6)) -> HistoryTimeBucket.LAST_7_DAYS
        else -> HistoryTimeBucket.EARLIER
    }
}

private fun historyBucketLabel(bucket: HistoryTimeBucket, lang: AppLanguage): String = when (bucket) {
    HistoryTimeBucket.TODAY -> Strings.tr(lang, "Today", "Сегодня", "今日", "今天", "오늘", "اليوم")
    HistoryTimeBucket.YESTERDAY -> Strings.tr(lang, "Yesterday", "Вчера", "昨日", "昨天", "어제", "أمس")
    HistoryTimeBucket.LAST_7_DAYS -> Strings.tr(lang, "Last 7 days", "Последние 7 дней", "過去7日間", "最近 7 天", "최근 7일", "آخر 7 أيام")
    HistoryTimeBucket.EARLIER -> Strings.tr(lang, "Earlier", "Ранее", "それ以前", "更早", "이전", "سابقاً")
}

private enum class HistoryMediaFilter { ALL, IMAGES, GIFS, VIDEOS }

private data class HistoryDisplayItem(
    val entry: HistoryEntity,
    val media: RemoteMedia,
    val bucket: HistoryTimeBucket,
    val flatIndex: Int
)

private sealed interface HistoryGridRow {
    val key: String

    data class Header(val bucket: HistoryTimeBucket, val count: Int) : HistoryGridRow {
        override val key: String = "header_${bucket.name}"
    }

    data class Post(val item: HistoryDisplayItem) : HistoryGridRow {
        override val key: String = "entry_${item.entry.id}"
    }
}

@Composable
fun BrowsingHistoryScreen(
    vm: GalleryViewModel,
    lang: AppLanguage,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val scheme = MaterialTheme.colorScheme
    val showMessage = LocalShowMessage.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current

    val rawEntries by vm.browsingHistoryFlow.collectAsState(initial = emptyList())
    var filterText by rememberSaveable { mutableStateOf("") }
    var appliedFilter by remember { mutableStateOf(filterText) }
    LaunchedEffect(Unit) {
        snapshotFlow { filterText }.collectLatest { text ->
            if (text.isNotBlank()) delay(180)
            appliedFilter = text
        }
    }
    var mediaFilter by rememberSaveable { mutableStateOf(HistoryMediaFilter.ALL) }
    var confirmClear by remember { mutableStateOf(false) }
    var selectedActionItem by remember { mutableStateOf<HistoryDisplayItem?>(null) }

    val favoriteByKey = remember(vm.favoritesList) {
        vm.favoritesList.associateBy { it.mediaKey }
    }
    val favoriteKeys = remember(vm.favoritesList) {
        vm.favoritesList.mapTo(HashSet()) { it.mediaKey }
    }

    // 将数据库记录映射为展示用媒体模型并过滤黑名单
    val visibleItems = remember(rawEntries, favoriteByKey, vm.tagBlacklist) {
        rawEntries.mapNotNull { entry ->
            val fav = entry.mediaKey.takeIf { it.isNotBlank() }?.let { favoriteByKey[it] }
            val fallback = entry.toRemoteMedia()
            val media = if (fav != null) {
                fallback.copy(
                    preview = fav.preview.ifBlank { fallback.preview },
                    sample = fav.sample.ifBlank { fallback.sample },
                    width = if (fav.width > 0) fav.width else fallback.width,
                    height = if (fav.height > 0) fav.height else fallback.height,
                    id = fav.id.ifBlank { fallback.id },
                    sourceId = fav.sourceId.ifBlank { fallback.sourceId },
                    tags = fav.tags.ifBlank { fallback.tags },
                    score = if (fav.score != 0) fav.score else fallback.score,
                    rating = fav.rating.ifBlank { fallback.rating }
                )
            } else {
                fallback
            }
            if (vm.isBlacklisted(media)) null else entry to media
        }
    }

    val queryFiltered = remember(visibleItems, appliedFilter) {
        val q = appliedFilter.trim().lowercase()
        if (q.isEmpty()) visibleItems
        else {
            val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
            visibleItems.filter { (_, media) ->
                val haystack = "${media.tags} ${media.source} ${media.sourceId}".lowercase()
                tokens.all { token -> haystack.contains(token) }
            }
        }
    }

    val counts = remember(queryFiltered) {
        mapOf(
            HistoryMediaFilter.ALL to queryFiltered.size,
            HistoryMediaFilter.IMAGES to queryFiltered.count { (_, m) -> !m.isVideo && !m.isGif },
            HistoryMediaFilter.GIFS to queryFiltered.count { (_, m) -> m.isGif },
            HistoryMediaFilter.VIDEOS to queryFiltered.count { (_, m) -> m.isVideo }
        )
    }

    val typeFiltered = remember(queryFiltered, mediaFilter) {
        queryFiltered.filter { (_, media) ->
            when (mediaFilter) {
                HistoryMediaFilter.ALL -> true
                HistoryMediaFilter.IMAGES -> !media.isVideo && !media.isGif
                HistoryMediaFilter.GIFS -> media.isGif
                HistoryMediaFilter.VIDEOS -> media.isVideo
            }
        }
    }

    val flatMediaList = remember(typeFiltered) {
        typeFiltered.map { it.second }
    }

    val gridRows = remember(typeFiltered) {
        val nowMs = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val grouped = LinkedHashMap<HistoryTimeBucket, MutableList<HistoryDisplayItem>>()
        typeFiltered.forEachIndexed { index, (entry, media) ->
            val bucket = classifyHistoryBucket(entry.at, nowMs, zoneId)
            grouped.getOrPut(bucket) { mutableListOf() }.add(
                HistoryDisplayItem(entry = entry, media = media, bucket = bucket, flatIndex = index)
            )
        }
        buildList {
            grouped.forEach { (bucket, items) ->
                add(HistoryGridRow.Header(bucket, items.size))
                items.forEach { add(HistoryGridRow.Post(it)) }
            }
        }
    }

    if (confirmClear) {
        ClearBrowsingHistorySheet(
            entries = visibleItems.size,
            lang = lang,
            onConfirm = {
                vm.clearBrowsingHistory { cleared ->
                    if (!cleared) {
                        showMessage(
                            Strings.tr(
                                lang,
                                "Could not clear browsing history",
                                "Не удалось очистить историю просмотров",
                                "閲覧履歴を消去できませんでした",
                                "无法清除浏览历史",
                                "보기 기록을 지우지 못했습니다",
                                "تعذر مسح سجل التصفح"
                            )
                        )
                    }
                }
            },
            onDismiss = { confirmClear = false }
        )
    }

    selectedActionItem?.let { item ->
        HistoryEntryActionSheet(
            item = item,
            lang = lang,
            onOpen = {
                selectedActionItem = null
                vm.openFullscreen(flatMediaList, item.flatIndex)
            },
            onRemove = {
                selectedActionItem = null
                vm.removeBrowsingHistoryItem(item.entry)
                showMessage(
                    Strings.tr(
                        lang,
                        "Removed from history",
                        "Удалено из истории",
                        "履歴から削除しました",
                        "已从历史记录移除",
                        "기록에서 삭제됨",
                        "تمت الإزالة من السجل"
                    )
                )
            },
            onDismiss = { selectedActionItem = null }
        )
    }

    val gridState = rememberLazyStaggeredGridState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        containerColor = scheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                })
            },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        browsingHistoryTitle(lang),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = Strings.tr(lang, "Back", "Назад", "戻る", "返回", "뒤로", "رجوع")
                        )
                    }
                },
                actions = {
                    if (visibleItems.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                confirmClear = true
                            },
                            shapes = IconButtonDefaults.shapes()
                        ) {
                            Icon(
                                Icons.Rounded.DeleteSweep,
                                contentDescription = Strings.tr(
                                    lang,
                                    "Clear history",
                                    "Очистить историю",
                                    "履歴を消去",
                                    "清除历史",
                                    "기록 지우기",
                                    "مسح السجل"
                                )
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.surface,
                    scrolledContainerColor = scheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (vm.isIncognito) {
                Surface(
                    shape = ShapeTokens.Large,
                    color = scheme.tertiaryContainer,
                    contentColor = scheme.onTertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .readableContentWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.VisibilityOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = Strings.tr(
                                lang,
                                "Incognito is on — new views aren't recorded",
                                "Инкогнито включён — новые просмотры не сохраняются",
                                "シークレットモード有効 — 新しい閲覧は記録されません",
                                "无痕模式已开启 — 不会记录新的浏览历史",
                                "시크릿 모드 켜짐 — 새 보기 기록이 저장되지 않습니다",
                                "الوضع المتخفي مفعل — لن يتم تسجيل المشاهدات الجديدة"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (visibleItems.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = scheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .readableContentWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .height(48.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (filterText.isEmpty()) {
                                Text(
                                    text = Strings.tr(
                                        lang,
                                        "Filter history by tag or source…",
                                        "Фильтр по тегу или источнику…",
                                        "タグやソースで絞り込み…",
                                        "按标签或来源筛选历史…",
                                        "태그 또는 소스로 필터…",
                                        "تصفية السجل حسب الوسم أو المصدر…"
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = filterText,
                                onValueChange = { filterText = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                                cursorBrush = SolidColor(scheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        AnimatedVisibility(
                            visible = filterText.isNotEmpty(),
                            enter = fadeIn(Motion.effectsDefault()) + scaleIn(Motion.spatialDefault()),
                            exit = fadeOut(Motion.effectsFast()) + scaleOut()
                        ) {
                            IconButton(
                                shapes = IconButtonDefaults.shapes(),
                                onClick = { filterText = "" }
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = Strings.clearBtn(lang),
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                val filterOptions = listOf(
                    HistoryMediaFilter.ALL to Strings.tr(lang, "All", "Все", "すべて", "全部", "전체", "الكل"),
                    HistoryMediaFilter.IMAGES to Strings.tr(lang, "Images", "Фото", "画像", "图片", "이미지", "صور"),
                    HistoryMediaFilter.GIFS to "GIF",
                    HistoryMediaFilter.VIDEOS to Strings.tr(lang, "Videos", "Видео", "動画", "视频", "동영상", "فيديو")
                )
                ToggleGroupColors {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentWidth(Alignment.CenterHorizontally)
                            .readableContentWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        filterOptions.forEachIndexed { index, (value, label) ->
                            val selected = mediaFilter == value
                            ToggleButton(
                                checked = selected,
                                onCheckedChange = { mediaFilter = value },
                                shapes = groupPosition(index, filterOptions.size).toggleShapes(),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = ButtonDefaults.MediumContainerHeight)
                                    .semantics { role = Role.Tab }
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                    Text(
                                        "${counts[value] ?: 0}",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (gridRows.isEmpty()) {
                val hasAnyHistory = visibleItems.isNotEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = scheme.surfaceContainerHigh,
                        modifier = Modifier.size(72.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (hasAnyHistory) Icons.Rounded.SearchOff else Icons.Rounded.History,
                                contentDescription = null,
                                tint = scheme.primary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = if (hasAnyHistory) {
                            Strings.tr(
                                lang,
                                "No matching history",
                                "Ничего не найдено",
                                "一致する履歴がありません",
                                "没有匹配的浏览记录",
                                "일치하는 기록이 없습니다",
                                "لا توجد نتائج مطابقة في السجل"
                            )
                        } else {
                            Strings.tr(
                                lang,
                                "No browsing history yet",
                                "История просмотров пуста",
                                "閲覧履歴はまだありません",
                                "暂无浏览历史",
                                "아직 보기 기록이 없습니다",
                                "لا يوجد سجل تصفح بعد"
                            )
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (hasAnyHistory) {
                            Strings.tr(
                                lang,
                                "Try a different keyword or filter",
                                "Попробуйте другой запрос или фильтр",
                                "別のキーワードやフィルターをお試しください",
                                "试试其他关键词或筛选条件",
                                "다른 키워드나 필터를 사용해 보세요",
                                "جرّب كلمة بحث أو تصفية أخرى"
                            )
                        } else {
                            Strings.tr(
                                lang,
                                "Posts you open in full view will appear here",
                                "Посты, которые вы откроете, появятся здесь",
                                "開いた投稿がここに表示されます",
                                "打开查看过的帖子会显示在这里",
                                "열어본 게시물이 여기에 표시됩니다",
                                "ستظهر المنشورات التي تفتحها هنا"
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val columnsCount = adaptiveColumns(2)
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columnsCount),
                    state = gridState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp + navBottom),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(
                        items = gridRows,
                        key = { it.key },
                        span = { row ->
                            when (row) {
                                is HistoryGridRow.Header -> StaggeredGridItemSpan.FullLine
                                is HistoryGridRow.Post -> StaggeredGridItemSpan.SingleLane
                            }
                        }
                    ) { row ->
                        when (row) {
                            is HistoryGridRow.Header -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = 2.dp, start = 4.dp, end = 4.dp)
                                ) {
                                    Text(
                                        text = historyBucketLabel(row.bucket, lang),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = scheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = scheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = "${row.count}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            is HistoryGridRow.Post -> {
                                val item = row.item
                                HistoryPostCard(
                                    media = item.media,
                                    isFavorite = item.media.mediaKey in favoriteKeys,
                                    modifier = Modifier.edgeReveal(gridState, row.key),
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        vm.openFullscreen(flatMediaList, item.flatIndex)
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        selectedActionItem = item
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryPostCard(
    media: RemoteMedia,
    isFavorite: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val ratio = remember(media.mediaKey) {
        if (media.width > 0 && media.height > 0) (media.width.toFloat() / media.height).coerceIn(0.55f, 1.6f)
        else 0.75f
    }
    val thumbUrl = remember(media.mediaKey, media.preview, media.sample, media.url) {
        if (media.isVideo) media.preview.ifBlank { media.sample.ifBlank { media.url } }
        else media.preview.ifBlank { media.sample.ifBlank { media.url } }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(ShapeTokens.LargeIncreased)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        AsyncImage(
            model = remember(thumbUrl) { ImageRequest.Builder(context).data(thumbUrl).crossfade(180).build() },
            contentDescription = media.tagList.take(4).joinToString(", "),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (media.isVideo || media.isGif) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            ) {
                Icon(
                    if (media.isVideo) Icons.Rounded.PlayArrow else Icons.Rounded.Gif,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(4.dp)
                        .size(16.dp)
                )
            }
        }
        if (isFavorite) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.5f),
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Icon(
                    Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFFF6B8B),
                    modifier = Modifier
                        .padding(4.dp)
                        .size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun HistoryEntryActionSheet(
    item: HistoryDisplayItem,
    lang: AppLanguage,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberExpandedSheetState()
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val closeThen: (() -> Unit) -> Unit = { action ->
        if (!closing) {
            closing = true
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                onDismiss()
                action()
            }
        }
    }
    SheetMotion {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = ShapeTokens.ExtraLargeTop
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp)
            ) {
                ExpressiveSheetHeader(
                    icon = Icons.Rounded.History,
                    title = item.media.source.ifBlank { browsingHistoryTitle(lang) },
                    subtitle = item.media.tagList.take(5).joinToString(" · ").ifBlank { null },
                    polygon = MaterialShapes.Cookie9Sided,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Button(
                    onClick = { closeThen(onOpen) },
                    shapes = ButtonDefaults.shapes(shape = ShapeTokens.Large, pressedShape = ButtonDefaults.pressedShape),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Icon(Icons.Rounded.OpenInFull, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        Strings.tr(lang, "Open post", "Открыть пост", "投稿を開く", "查看详情", "게시물 열기", "فتح المنشور"),
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = { closeThen(onRemove) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    shapes = ButtonDefaults.shapes(shape = ShapeTokens.Large, pressedShape = ButtonDefaults.pressedShape),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        Strings.tr(
                            lang,
                            "Remove from history",
                            "Удалить из истории",
                            "履歴から削除",
                            "从浏览历史移除",
                            "기록에서 삭제",
                            "إزالة من السجل"
                        ),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun ClearBrowsingHistorySheet(
    entries: Int,
    lang: AppLanguage,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberExpandedSheetState()
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val close: (() -> Unit) -> Unit = { after ->
        if (!closing) {
            closing = true
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                after()
                onDismiss()
            }
        }
    }
    SheetMotion {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = ShapeTokens.ExtraLargeTop
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp)
            ) {
                ExpressiveSheetHeader(
                    icon = Icons.Rounded.DeleteSweep,
                    title = Strings.tr(
                        lang,
                        "Clear browsing history?",
                        "Очистить историю просмотров?",
                        "閲覧履歴を消去しますか？",
                        "清除浏览历史？",
                        "보기 기록을 지울까요?",
                        "مسح سجل التصفح؟"
                    ),
                    subtitle = Strings.tr(lang, "Entries: $entries", "Записей: $entries", "記録: $entries", "记录：$entries", "기록 ${entries}개", "السجلات: $entries"),
                    polygon = MaterialShapes.Burst,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = Strings.tr(
                        lang,
                        "Viewed posts will be cleared from browsing history. Favorites and downloads stay.",
                        "Просмотренные посты будут удалены из истории. Избранное и загрузки останутся.",
                        "閲覧した投稿の履歴を消去します。お気に入りと保存済みは残ります。",
                        "将清除已查看帖子的浏览历史记录，收藏和下载记录会保留。",
                        "본 게시물 기록이 삭제됩니다. 즐겨찾기와 다운로드는 유지됩니다.",
                        "سيتم مسح سجل المنشورات التي تمت مشاهدتها. تبقى المفضلة والتنزيلات."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { close {} },
                        shapes = ButtonDefaults.shapes(shape = ShapeTokens.Large, pressedShape = ButtonDefaults.pressedShape),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(Strings.tr(lang, "Cancel", "Отмена", "キャンセル", "取消", "취소", "إلغاء"))
                    }
                    Button(
                        onClick = { close(onConfirm) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        shapes = ButtonDefaults.shapes(shape = ShapeTokens.Large, pressedShape = ButtonDefaults.pressedShape),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(Strings.tr(lang, "Clear", "Очистить", "消去", "清除", "지우기", "مسح"))
                    }
                }
            }
        }
    }
}
