package com.example.feature.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.core.ui.components.OrbitEmptyState
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitOverlayWindowBarsEffect
import com.example.core.ui.theme.OrbitReaderDarkColors
import com.example.core.ui.theme.OrbitReaderLightColors
import com.example.core.ui.theme.OrbitReaderSepiaColors
import com.example.core.ui.theme.OrbitReaderThemeColors
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.reader.model.ReaderArticle
import com.example.feature.reader.model.ReaderBlock
import com.example.feature.reader.model.ReaderBlockType
import com.example.feature.reader.model.ReaderDisplaySettings
import com.example.feature.reader.model.ReaderFontStyle
import com.example.feature.reader.model.ReaderLoadState
import com.example.feature.reader.model.ReaderTheme

private typealias ReaderColors = OrbitReaderThemeColors

@Composable
private fun rememberReaderColors(readerTheme: ReaderTheme): ReaderColors {
    val scheme = MaterialTheme.colorScheme
    return remember(readerTheme, scheme) {
        when (readerTheme) {
            ReaderTheme.LIGHT -> OrbitReaderLightColors
            ReaderTheme.SEPIA -> OrbitReaderSepiaColors
            ReaderTheme.DARK -> OrbitReaderDarkColors
            ReaderTheme.SYSTEM -> OrbitReaderThemeColors(
                background = scheme.background,
                surface = scheme.surfaceContainerLow,
                onSurface = scheme.onSurface,
                onSurfaceMuted = scheme.onSurfaceVariant,
                divider = scheme.outlineVariant.copy(alpha = 0.55f),
                accent = scheme.primary,
                codeBackground = scheme.surfaceContainerHighest,
                isDark = scheme.background.luminance() < 0.5f
            )
        }
    }
}

@Composable
fun ReaderModeOverlay(
    state: ReaderLoadState,
    settings: ReaderDisplaySettings,
    onSettingsChanged: (ReaderDisplaySettings) -> Unit,
    onRetry: () -> Unit,
    onCopyText: (ReaderArticle) -> Unit,
    onShareArticle: (ReaderArticle) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        ReaderModeContent(
            state = state,
            settings = settings,
            onSettingsChanged = onSettingsChanged,
            onRetry = onRetry,
            onCopyText = onCopyText,
            onShareArticle = onShareArticle,
            onDismiss = onDismiss
        )
    }
}

@Composable
fun ReaderModeContent(
    state: ReaderLoadState,
    settings: ReaderDisplaySettings,
    onSettingsChanged: (ReaderDisplaySettings) -> Unit,
    onRetry: () -> Unit,
    onCopyText: (ReaderArticle) -> Unit,
    onShareArticle: (ReaderArticle) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = rememberReaderColors(settings.theme)
    val listState = rememberLazyListState()
    var showAppearanceBar by remember { mutableStateOf(false) }

    val scrollProgress by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total <= 1) return@derivedStateOf 0f
            val firstVisible = info.visibleItemsInfo.firstOrNull() ?: return@derivedStateOf 0f
            val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf 0f
            if (lastVisible.index >= total - 1 &&
                lastVisible.offset + lastVisible.size <= info.viewportEndOffset
            ) {
                1f
            } else {
                val denom = (total - 1).coerceAtLeast(1).toFloat()
                (firstVisible.index.toFloat() / denom).coerceIn(0f, 1f)
            }
        }
    }

    val readyArticle = (state as? ReaderLoadState.Ready)?.article

    OrbitOverlayWindowBarsEffect(darkTheme = colors.isDark)
    BackHandler(onBack = onDismiss)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("reader_mode_overlay"),
        color = colors.background,
        contentColor = colors.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = OrbitSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("reader_close_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.reader_close_desc),
                        tint = colors.onSurface
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = OrbitSpacing.xs)
                ) {
                    Text(
                        text = readyArticle?.siteName ?: stringResource(R.string.reader_mode_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (readyArticle != null) {
                        Text(
                            text = stringResource(
                                R.string.reader_read_stats,
                                readyArticle.estimatedReadMinutes,
                                readyArticle.wordCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (readyArticle != null) {
                    IconButton(
                        onClick = { onCopyText(readyArticle) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("reader_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.reader_copy_text),
                            tint = colors.onSurfaceMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = { onShareArticle(readyArticle) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("reader_share_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = stringResource(R.string.reader_share_article),
                            tint = colors.onSurfaceMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                IconButton(
                    onClick = { showAppearanceBar = !showAppearanceBar },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("reader_appearance_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.TextFields,
                        contentDescription = stringResource(R.string.reader_appearance_desc),
                        tint = if (showAppearanceBar) colors.accent else colors.onSurfaceMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (readyArticle != null) {
                LinearProgressIndicator(
                    progress = { scrollProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .testTag("reader_progress_bar"),
                    color = colors.accent,
                    trackColor = colors.divider
                )
            } else {
                HorizontalDivider(thickness = OrbitBorders.Divider, color = colors.divider)
            }

            AnimatedVisibility(
                visible = showAppearanceBar,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                ReaderAppearanceControls(
                    settings = settings,
                    colors = colors,
                    onSettingsChanged = onSettingsChanged
                )
            }

            when (state) {
                is ReaderLoadState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("reader_loading_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                strokeWidth = 2.5.dp,
                                color = colors.accent
                            )
                            Text(
                                text = stringResource(R.string.reader_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceMuted
                            )
                        }
                    }
                }
                is ReaderLoadState.Empty -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(OrbitSpacing.lg)
                            .testTag("reader_empty_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.md)
                        ) {
                            OrbitEmptyState(
                                title = stringResource(R.string.reader_empty_title),
                                subtitle = state.reason
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                                OrbitSecondaryButton(
                                    text = stringResource(R.string.reader_retry),
                                    onClick = onRetry,
                                    icon = Icons.Outlined.Refresh
                                )
                                OrbitPrimaryButton(
                                    text = stringResource(R.string.reader_open_original),
                                    onClick = onDismiss,
                                    icon = Icons.AutoMirrored.Outlined.OpenInNew
                                )
                            }
                        }
                    }
                }
                is ReaderLoadState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(OrbitSpacing.lg)
                            .testTag("reader_error_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.md)
                        ) {
                            OrbitEmptyState(
                                title = stringResource(R.string.reader_error_title),
                                subtitle = state.message
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                                OrbitSecondaryButton(
                                    text = stringResource(R.string.reader_retry),
                                    onClick = onRetry,
                                    icon = Icons.Outlined.Refresh
                                )
                                OrbitPrimaryButton(
                                    text = stringResource(R.string.reader_open_original),
                                    onClick = onDismiss,
                                    icon = Icons.AutoMirrored.Outlined.OpenInNew
                                )
                            }
                        }
                    }
                }
                is ReaderLoadState.Ready -> {
                    val fontFamily = when (settings.fontStyle) {
                        ReaderFontStyle.SERIF -> FontFamily.Serif
                        ReaderFontStyle.SANS -> FontFamily.SansSerif
                    }
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 680.dp)
                                .testTag("reader_article_list"),
                            contentPadding = PaddingValues(
                                horizontal = OrbitSpacing.lg,
                                vertical = OrbitSpacing.lg
                            ),
                            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.md)
                        ) {
                            item(key = "header") {
                                Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)) {
                                    Text(
                                        text = state.article.title,
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontFamily = fontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = (settings.fontSizeSp + 8f).sp,
                                            lineHeight = (settings.fontSizeSp + 14f).sp
                                        ),
                                        color = colors.onSurface
                                    )
                                    val metaParts = listOfNotNull(
                                        state.article.byline,
                                        state.article.siteName
                                    ).joinToString(" · ")
                                    if (metaParts.isNotBlank()) {
                                        Text(
                                            text = metaParts,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceMuted
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(OrbitSpacing.xxs))
                                    HorizontalDivider(
                                        thickness = OrbitBorders.Divider,
                                        color = colors.divider
                                    )
                                }
                            }

                            state.article.leadImageUrl?.let { imageUrl ->
                                item(key = "lead_image") {
                                    AsyncImage(
                                        model = imageUrl,
                                        contentDescription = state.article.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 140.dp, max = 280.dp)
                                            .clip(OrbitShapeTokens.Card)
                                    )
                                }
                            }

                            itemsIndexed(
                                items = state.article.blocks,
                                key = { index, block -> "${block.type.name}_$index" }
                            ) { _, block ->
                                ReaderBlockItem(
                                    block = block,
                                    fontFamily = fontFamily,
                                    fontSizeSp = settings.fontSizeSp,
                                    lineHeightMultiplier = settings.lineHeightMultiplier,
                                    colors = colors
                                )
                            }

                            item(key = "footer") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = OrbitSpacing.lg, bottom = OrbitSpacing.xl),
                                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                                ) {
                                    HorizontalDivider(
                                        thickness = OrbitBorders.Divider,
                                        color = colors.divider
                                    )
                                    OrbitSecondaryButton(
                                        text = stringResource(R.string.reader_open_original),
                                        onClick = onDismiss,
                                        icon = Icons.AutoMirrored.Outlined.OpenInNew,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("reader_footer_open_original")
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderBlockItem(
    block: ReaderBlock,
    fontFamily: FontFamily,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    colors: ReaderColors
) {
    val bodyLineHeight = (fontSizeSp * lineHeightMultiplier).sp
    when (block.type) {
        ReaderBlockType.HEADING_2 -> Text(
            text = block.text,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = fontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = (fontSizeSp + 4f).sp,
                lineHeight = (fontSizeSp + 10f).sp
            ),
            color = colors.onSurface,
            modifier = Modifier.padding(top = OrbitSpacing.xs)
        )
        ReaderBlockType.HEADING_3 -> Text(
            text = block.text,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = fontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = (fontSizeSp + 2f).sp,
                lineHeight = (fontSizeSp + 8f).sp
            ),
            color = colors.onSurface,
            modifier = Modifier.padding(top = OrbitSpacing.xxs)
        )
        ReaderBlockType.QUOTE -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = OrbitSpacing.xxs)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .heightIn(min = 24.dp)
                    .background(colors.accent.copy(alpha = 0.55f), RoundedCornerShape(2.dp))
                    .align(Alignment.CenterVertically)
            )
            Text(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = fontFamily,
                    fontStyle = FontStyle.Italic,
                    fontSize = fontSizeSp.sp,
                    lineHeight = bodyLineHeight
                ),
                color = colors.onSurfaceMuted,
                modifier = Modifier.padding(start = OrbitSpacing.sm)
            )
        }
        ReaderBlockType.LIST_ITEM -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = "•",
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = fontSizeSp.sp,
                    lineHeight = bodyLineHeight,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurfaceMuted
            )
            Text(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = fontFamily,
                    fontSize = fontSizeSp.sp,
                    lineHeight = bodyLineHeight
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
        ReaderBlockType.CODE -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = OrbitShapeTokens.Compact,
            color = colors.codeBackground,
            border = BorderStroke(OrbitBorders.Hairline, colors.divider)
        ) {
            Text(
                text = block.text,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = (fontSizeSp - 2.5f).coerceAtLeast(12f).sp,
                    lineHeight = (fontSizeSp * 1.35f).sp
                ),
                color = colors.onSurface,
                modifier = Modifier.padding(OrbitSpacing.sm)
            )
        }
        ReaderBlockType.PARAGRAPH -> Text(
            text = block.text,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontFamily = fontFamily,
                fontSize = fontSizeSp.sp,
                lineHeight = bodyLineHeight
            ),
            color = colors.onSurface
        )
    }
}

@Composable
private fun ReaderAppearanceControls(
    settings: ReaderDisplaySettings,
    colors: ReaderColors,
    onSettingsChanged: (ReaderDisplaySettings) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("reader_appearance_panel"),
        color = colors.surface,
        border = BorderStroke(OrbitBorders.Hairline, colors.divider)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ReaderTheme.entries.forEach { option ->
                    val selected = settings.theme == option
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(OrbitShapeTokens.Pill)
                            .clickable { onSettingsChanged(settings.copy(theme = option)) }
                            .testTag("reader_theme_${option.name.lowercase()}"),
                        shape = OrbitShapeTokens.Pill,
                        color = if (selected) colors.accent else colors.background,
                        border = BorderStroke(OrbitBorders.Hairline, colors.divider)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (selected) colors.background else colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    ReaderFontStyle.entries.forEach { font ->
                        val selected = settings.fontStyle == font
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(OrbitShapeTokens.Pill)
                                .clickable { onSettingsChanged(settings.copy(fontStyle = font)) }
                                .testTag("reader_font_${font.name.lowercase()}"),
                            shape = OrbitShapeTokens.Pill,
                            color = if (selected) colors.accent else colors.background,
                            border = BorderStroke(OrbitBorders.Hairline, colors.divider)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = font.label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = if (font == ReaderFontStyle.SERIF) {
                                            FontFamily.Serif
                                        } else {
                                            FontFamily.SansSerif
                                        },
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (selected) colors.background else colors.onSurface
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xxs)
                ) {
                    IconButton(
                        onClick = {
                            val next = (settings.fontSizeSp - 1.5f).coerceIn(14f, 24f)
                            onSettingsChanged(settings.copy(fontSizeSp = next))
                        },
                        enabled = settings.fontSizeSp > 14f,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("reader_font_decrease")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Remove,
                            contentDescription = stringResource(R.string.reader_font_smaller_desc),
                            tint = colors.onSurface
                        )
                    }
                    Text(
                        text = "${settings.fontSizeSp.toInt()}sp",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceMuted
                    )
                    IconButton(
                        onClick = {
                            val next = (settings.fontSizeSp + 1.5f).coerceIn(14f, 24f)
                            onSettingsChanged(settings.copy(fontSizeSp = next))
                        },
                        enabled = settings.fontSizeSp < 24f,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("reader_font_increase")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.reader_font_larger_desc),
                            tint = colors.onSurface
                        )
                    }
                }
            }
        }
    }
}
