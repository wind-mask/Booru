@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.booru.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.booru.app.Rating
import com.booru.app.RemoteMedia
import com.booru.app.data.AppLanguage
import com.booru.app.data.GridLayoutMode
import com.booru.app.data.ImageQuality
import com.booru.app.data.Strings
import com.booru.app.data.TagClassifier
import com.booru.app.data.TagTranslationMode
import com.booru.app.data.TagTranslationStore

/**
 * 返回排布模式对应的图标，用于快捷入口视觉提示。
 */
internal fun layoutModeIcon(mode: GridLayoutMode): ImageVector = when (mode) {
    GridLayoutMode.STAGGERED -> Icons.Rounded.Dashboard
    GridLayoutMode.UNIFORM -> Icons.Rounded.GridView
    GridLayoutMode.FEED -> Icons.Rounded.ViewAgenda
}

/**
 * 根据排布模式与缩略图列数档位计算网格列策略。
 */
@Composable
internal fun gridCellsFor(mode: GridLayoutMode, columnsSetting: Int): StaggeredGridCells = when {
    mode == GridLayoutMode.FEED -> StaggeredGridCells.Fixed(1)
    columnsSetting in 1..4 -> StaggeredGridCells.Fixed(adaptiveColumns(columnsSetting))
    else -> StaggeredGridCells.Adaptive(minSize = 175.dp)
}

/**
 * 根据排布模式与列数档位返回网格间距。
 */
internal fun gridSpacingDp(mode: GridLayoutMode, columnsSetting: Int): Dp = when {
    mode == GridLayoutMode.FEED -> 14.dp
    columnsSetting == 4 -> 4.dp
    else -> 8.dp
}

/**
 * 排布模式与缩略图大小设置底部弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GridLayoutBottomSheet(
    lang: AppLanguage,
    currentMode: GridLayoutMode,
    currentColumns: Int,
    onModeSelected: (GridLayoutMode) -> Unit,
    onColumnsSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberExpandedSheetState()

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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ExpressiveSheetHeader(
                    icon = layoutModeIcon(currentMode),
                    title = Strings.layoutSettingsTitle(lang),
                    subtitle = Strings.layoutModeDesc(currentMode, lang),
                    polygon = MaterialShapes.Sunny,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )

                Text(
                    text = Strings.layoutModeTitle(lang),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp)
                )

                val modes = GridLayoutMode.entries
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    modes.forEachIndexed { index, mode ->
                        val selected = mode == currentMode
                        Surface(
                            onClick = { onModeSelected(mode) },
                            shape = segmentedListShape(index, modes.size),
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = ShapeTokens.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = layoutModeIcon(mode),
                                            contentDescription = null,
                                            tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = Strings.layoutModeLabel(mode, lang),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = Strings.layoutModeDesc(mode, lang),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = Strings.thumbnailSizeTitle(lang),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp)
                    )

                    val sizeOptions = listOf(0, 1, 2, 3, 4)
                    val enabled = currentMode != GridLayoutMode.FEED
                    ToggleGroupColors {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                        ) {
                            sizeOptions.forEachIndexed { index, cols ->
                                val isSelected = currentColumns == cols
                                ToggleButton(
                                    checked = isSelected,
                                    enabled = enabled,
                                    onCheckedChange = { onColumnsSelected(cols) },
                                    shapes = groupPosition(index, sizeOptions.size).toggleShapes(),
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .semantics { role = Role.RadioButton }
                                ) {
                                    Text(
                                        text = Strings.thumbnailSizeLabel(cols, lang),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (!enabled) {
                        Text(
                            text = Strings.feedSingleColumnHint(lang),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 单列大图信息流卡片，同时供浏览页与收藏页在 FEED 模式下使用。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun FeedMediaCard(
    media: RemoteMedia,
    aspectRatio: Float,
    isFavorite: Boolean,
    quality: ImageQuality,
    lang: AppLanguage,
    translationMode: TagTranslationMode,
    folder: String? = null,
    enableDoubleTapFavorite: Boolean = true,
    onFavoriteClick: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var showHeartBurst by remember { mutableStateOf(false) }
    var burstLiked by remember { mutableStateOf(true) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val animatedScale by animateFloatAsState(
        targetValue = if (isPressed) 0.985f else 1f,
        animationSpec = Motion.spatialFast(),
        label = "feedCardScale"
    )

    var useFallback by remember(media.mediaKey) { mutableStateOf(false) }
    var isError by remember(media.mediaKey) { mutableStateOf(false) }
    var retryKey by remember(media.mediaKey) { mutableIntStateOf(0) }

    val useTiledThumbnail = !media.isVideo && !media.isGif && media.width > 0 &&
        media.height.toFloat() / media.width >= 3f && quality != ImageQuality.SAVER && !useFallback

    val imageModel = remember(media.mediaKey, useFallback, quality, retryKey) {
        val targetUrl = if (useFallback) {
            media.preview.ifBlank { media.gridImageUrl(false) }
        } else {
            media.gridImageUrl(quality != ImageQuality.SAVER)
        }
        ImageRequest.Builder(context)
            .data(targetUrl)
            .crossfade(180)
            .allowHardware(true)
            .apply { if (retryKey > 0) memoryCacheKeyExtra("retry", retryKey.toString()) }
            .build()
    }

    val previewTags = remember(media.mediaKey) { media.tagList.take(5) }
    val translationVersion = TagTranslationStore.version
    LaunchedEffect(previewTags, translationMode, lang, translationVersion) {
        if (previewTags.isNotEmpty() && TagTranslationStore.isReady && translationMode.isActiveFor(lang)) {
            TagTranslationStore.preload(previewTags)
        }
    }

    val description = remember(media.mediaKey) {
        "${media.source}: ${media.tagList.take(4).joinToString(", ")}"
    }

    Card(
        shape = ShapeTokens.ExtraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = animatedScale
                scaleY = animatedScale
            }
            .clip(ShapeTokens.ExtraLarge)
            .then(
                if (enableDoubleTapFavorite) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = {
                            if (isError) {
                                useFallback = false
                                isError = false
                                retryKey++
                            } else {
                                onClick()
                            }
                        },
                        onDoubleClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            burstLiked = !isFavorite
                            onFavoriteClick()
                            showHeartBurst = true
                        }
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = {
                            if (isError) {
                                useFallback = false
                                isError = false
                                retryKey++
                            } else {
                                onClick()
                            }
                        }
                    )
                }
            )
            .semantics { contentDescription = description }
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio.coerceIn(0.65f, 1.55f))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                GridThumbnail(
                    model = imageModel,
                    tiled = useTiledThumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onState = { state ->
                        when (state) {
                            is AsyncImagePainter.State.Error -> {
                                if (!useFallback && media.preview.isNotBlank() && media.preview != imageModel.data) {
                                    useFallback = true
                                } else {
                                    isError = true
                                }
                            }
                            is AsyncImagePainter.State.Success -> isError = false
                            else -> Unit
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (isError) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Rounded.BrokenImage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (media.isVideo || media.isGif) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.65f),
                        contentColor = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        if (media.isVideo) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .size(16.dp)
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Gif,
                                contentDescription = null,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .size(24.dp)
                            )
                        }
                    }
                }

                HeartBurstOverlay(
                    visible = showHeartBurst,
                    liked = burstLiked,
                    onAnimationEnd = { showHeartBurst = false }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = media.source,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }

                    if (folder != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = folder,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (media.ratingType != Rating.UNKNOWN) {
                        val ratingText = when (media.ratingType) {
                            Rating.SAFE -> Strings.ratingSafe(lang)
                            Rating.QUESTIONABLE -> Strings.ratingQuestionable(lang)
                            Rating.EXPLICIT -> Strings.ratingExplicit(lang)
                            else -> ""
                        }
                        if (ratingText.isNotEmpty()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest
                            ) {
                                Text(
                                    text = ratingText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (media.score > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(start = 2.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = formatCompactCount(media.score),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    val favScale = remember { Animatable(1f) }
                    var lastFav by remember(media.mediaKey) { mutableStateOf(isFavorite) }
                    LaunchedEffect(isFavorite) {
                        if (isFavorite != lastFav) {
                            lastFav = isFavorite
                            if (isFavorite) {
                                favScale.snapTo(0.7f)
                                favScale.animateTo(1f, Motion.spatialFast())
                            }
                        }
                    }
                    val favBg by animateColorAsState(
                        targetValue = if (isFavorite) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        animationSpec = Motion.effectsDefault(),
                        label = "feedFavBg"
                    )
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onFavoriteClick()
                        },
                        shape = CircleShape,
                        color = favBg,
                        modifier = Modifier
                            .size(36.dp)
                            .graphicsLayer {
                                scaleX = favScale.value
                                scaleY = favScale.value
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = null,
                                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (previewTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        previewTags.forEach { rawTag ->
                            val classified = remember(rawTag) { TagClassifier.classify(rawTag) }
                            val label = remember(rawTag, classified.displayTag, lang, translationMode, translationVersion) {
                                TagTranslationStore.formatDisplayTag(
                                    rawTag = classified.rawTag,
                                    displayTag = classified.displayTag,
                                    lang = lang,
                                    mode = translationMode
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
