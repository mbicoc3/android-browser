package com.example.feature.tabs.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.StartBackgroundMode
import com.example.core.network.FaviconExtractor
import com.example.core.ui.theme.OrbitDarkSolidStartBg
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitLightSolidStartBg
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.isOrbitDarkTheme
import com.example.feature.browser.model.BrowserTabModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun TabPreviewViewport(
    tab: BrowserTabModel,
    isStartPage: Boolean,
    previewBitmap: Bitmap?,
    themeMode: AppThemeMode,
    startBackgroundMode: StartBackgroundMode,
    startWallpaperUri: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    when {
        isStartPage -> {
            StartPageMiniPreview(
                isIncognito = tab.isIncognito,
                themeMode = themeMode,
                backgroundMode = startBackgroundMode,
                wallpaperUri = startWallpaperUri,
                compact = compact,
                modifier = modifier
            )
        }
        previewBitmap != null -> {
            val imageBitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = tab.title,
                alignment = Alignment.TopCenter,
                contentScale = ContentScale.Crop,
                modifier = modifier
            )
        }
        else -> {
            val host = UrlUtils.extractHost(tab.url).ifBlank { "Web" }
            val accent = if (tab.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                modifier = modifier.background(
                    Brush.verticalGradient(
                        colors = listOf(
                            accent.copy(alpha = if (compact) 0.16f else 0.13f),
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                        )
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                    modifier = Modifier.padding(horizontal = OrbitSpacing.xs)
                ) {
                    TabFaviconAvatar(
                        tab = tab,
                        isStartPage = false,
                        accentColor = accent,
                        size = if (compact) 26.dp else 36.dp
                    )
                    Text(
                        text = host,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun TabFaviconAvatar(
    tab: BrowserTabModel,
    isStartPage: Boolean,
    accentColor: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cachedIconFile by produceState<File?>(initialValue = null, tab.url, isStartPage, tab.isIncognito) {
        value = if (isStartPage || tab.isIncognito) {
            null
        } else {
            withContext(Dispatchers.IO) {
                FaviconExtractor.cachedIconFileForUrl(context, tab.url)
                    ?.takeIf { it.exists() && it.length() > 100L }
            }
        }
    }
    var iconLoadFailed by remember(cachedIconFile?.absolutePath) { mutableStateOf(false) }

    if (cachedIconFile != null && !iconLoadFailed) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.size(size)
        ) {
            AsyncImage(
                model = remember(cachedIconFile?.absolutePath) {
                    ImageRequest.Builder(context)
                        .data(cachedIconFile)
                        .crossfade(false)
                        .build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { iconLoadFailed = true },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        }
    } else {
        Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.14f),
            modifier = modifier.size(size)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = when {
                        tab.isIncognito -> Icons.Outlined.Security
                        isStartPage -> Icons.Outlined.Home
                        else -> Icons.Outlined.Public
                    },
                    contentDescription = null,
                    tint = if (tab.isIncognito) OrbitIncognitoPurple else accentColor,
                    modifier = Modifier.size(size * 0.62f)
                )
            }
        }
    }
}

@Composable
internal fun StartPageMiniPreview(
    isIncognito: Boolean,
    themeMode: AppThemeMode,
    backgroundMode: StartBackgroundMode,
    wallpaperUri: String,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val isDark = isOrbitDarkTheme(themeMode)
    val solidBg = if (isDark || isIncognito) OrbitDarkSolidStartBg else OrbitLightSolidStartBg
    Box(
        modifier = modifier.background(solidBg),
        contentAlignment = Alignment.Center
    ) {
        if (!isIncognito && backgroundMode == StartBackgroundMode.IMAGE && wallpaperUri.isNotBlank()) {
            val resolvedSource: Any = remember(wallpaperUri) {
                if (wallpaperUri.startsWith("/")) {
                    File(wallpaperUri).takeIf { it.exists() } ?: wallpaperUri
                } else {
                    wallpaperUri
                }
            }
            AsyncImage(
                model = resolvedSource,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.25f))
            )
        }
        if (compact) {
            Icon(
                imageVector = if (isIncognito) Icons.Outlined.Security else Icons.Outlined.Home,
                contentDescription = null,
                tint = if (isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 14.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (isIncognito) "Private Search" else "Search",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.84f))
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TabCloseButton(
    tabId: String,
    onClose: () -> Unit,
    borderless: Boolean = true
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(28.dp)
                .testTag("close_tab_$tabId")
        ) {
            if (borderless) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}
