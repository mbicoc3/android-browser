package com.example.feature.browser.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.R
import com.example.core.datastore.BUILT_IN_WALLPAPERS
import com.example.core.datastore.BuiltInWallpaperPreset
import com.example.core.datastore.DEFAULT_START_WALLPAPER_URL
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.isBuiltInWallpaperUrl
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetKicker
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.OrbitLightOnSurface
import java.io.File

@Composable
fun RecentWallpapersSection(
    recentWallpapers: List<String>,
    activeWallpaperUri: String,
    backgroundMode: StartBackgroundMode,
    onSelectRecent: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleRecents = remember(recentWallpapers) {
        recentWallpapers.filter { uri ->
            !isBuiltInWallpaperUrl(uri) && (!uri.startsWith("/") || File(uri).exists())
        }
    }
    if (visibleRecents.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitSheetKicker(text = stringResource(R.string.customize_recent_wallpapers))
            if (visibleRecents.size > 1) {
                OrbitGhostButton(
                    text = stringResource(R.string.action_clear),
                    onClick = onClearAll,
                    modifier = Modifier.testTag("customize_clear_recent_wallpapers")
                )
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("customize_recent_wallpapers_row"),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            itemsIndexed(
                items = visibleRecents,
                key = { _, item -> item }
            ) { index, uri ->
                val isSelected = backgroundMode == StartBackgroundMode.IMAGE &&
                    activeWallpaperUri == uri
                WallpaperThumbnailCard(
                    imageModel = uri,
                    contentDesc = stringResource(R.string.customize_recent_wallpapers),
                    selected = isSelected,
                    disableDiskCache = !uri.startsWith("/"),
                    onClick = { onSelectRecent(uri) },
                    onRemove = { onRemoveRecent(uri) },
                    cardTestTag = "customize_recent_$index",
                    removeTestTag = "customize_recent_remove_$index",
                    modifier = Modifier
                        .width(72.dp)
                        .height(108.dp)
                )
            }
        }
    }
}

@Composable
fun BuiltInWallpapersSection(
    activeWallpaperUri: String,
    backgroundMode: StartBackgroundMode,
    presets: List<BuiltInWallpaperPreset> = BUILT_IN_WALLPAPERS,
    useGrid: Boolean = false,
    onSelectPreset: (BuiltInWallpaperPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OrbitSheetKicker(text = stringResource(R.string.customize_builtin_wallpapers))
        if (useGrid) {
            val rows = remember(presets) { presets.chunked(4) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("customize_builtin_wallpapers_grid"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rows.forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = backgroundMode == StartBackgroundMode.IMAGE &&
                                activeWallpaperUri == preset.imageUrl
                            WallpaperThumbnailCard(
                                imageModel = preset.imageUrl,
                                contentDesc = stringResource(R.string.customize_builtin_wallpapers),
                                selected = isSelected,
                                disableDiskCache = true,
                                onClick = { onSelectPreset(preset) },
                                onRemove = null,
                                cardTestTag = "customize_builtin_${preset.id}",
                                removeTestTag = null,
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(2f / 3f)
                            )
                        }
                        repeat(4 - rowPresets.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("customize_builtin_wallpapers_row"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 4.dp)
            ) {
                items(
                    items = presets,
                    key = { it.id }
                ) { preset ->
                    val isSelected = backgroundMode == StartBackgroundMode.IMAGE &&
                        activeWallpaperUri == preset.imageUrl
                    WallpaperThumbnailCard(
                        imageModel = preset.imageUrl,
                        contentDesc = stringResource(R.string.customize_builtin_wallpapers),
                        selected = isSelected,
                        disableDiskCache = true,
                        onClick = { onSelectPreset(preset) },
                        onRemove = null,
                        cardTestTag = "customize_builtin_${preset.id}",
                        removeTestTag = null,
                        modifier = Modifier
                            .width(74.dp)
                            .height(110.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun WallpaperThumbnailCard(
    imageModel: String,
    contentDesc: String,
    selected: Boolean,
    disableDiskCache: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
    cardTestTag: String,
    removeTestTag: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val requestModel = remember(imageModel, disableDiskCache, context) {
        val data: Any = if (imageModel.startsWith("/")) File(imageModel) else imageModel
        ImageRequest.Builder(context)
            .data(data)
            .size(320, 480)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .diskCachePolicy(if (disableDiskCache) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(OrbitMotion.FastMs)
            .build()
    }
    val borderStroke = if (selected) {
        BorderStroke(OrbitBorders.HighlightedCard, MaterialTheme.colorScheme.onSurface)
    } else {
        BorderStroke(OrbitBorders.Standard, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
    }

    Surface(
        shape = OrbitShapeTokens.Tile,
        border = borderStroke,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .clip(OrbitShapeTokens.Tile)
            .clickable(onClick = onClick)
            .testTag(cardTestTag)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(22.dp)
            )

            AsyncImage(
                model = requestModel,
                contentDescription = contentDesc,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            if (selected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            if (onRemove != null && removeTestTag != null) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(22.dp)
                            .testTag(removeTestTag)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = OrbitLightOnSurface.copy(alpha = 0.72f),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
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
internal fun SetWallpaperUrlDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onApplyDirectUrl: (String) -> Unit,
    onCropUrl: (String) -> Unit
) {
    var url by remember {
        mutableStateOf(
            if ((initialUrl.startsWith("http://", ignoreCase = true) ||
                    initialUrl.startsWith("https://", ignoreCase = true)) &&
                !isBuiltInWallpaperUrl(initialUrl)
            ) {
                initialUrl
            } else {
                ""
            }
        )
    }
    val trimmed = url.trim()
    val isValid = trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)

    OrbitDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.customize_image_url_title),
        icon = Icons.Outlined.Link,
        actions = {
            OrbitGhostButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss
            )
            OrbitSecondaryButton(
                text = stringResource(R.string.customize_crop_action),
                icon = Icons.Outlined.Crop,
                onClick = { onCropUrl(trimmed) },
                enabled = isValid,
                modifier = Modifier
                    .weight(1f)
                    .testTag("customize_url_crop_button")
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.wallpaper_adjust_save),
                onClick = { onApplyDirectUrl(trimmed) },
                enabled = isValid,
                modifier = Modifier
                    .weight(1f)
                    .testTag("customize_url_apply_button")
            )
        }
    ) {
        OrbitTextField(
            value = url,
            onValueChange = { url = it },
            label = stringResource(R.string.customize_url_label),
            placeholder = "https://...",
            singleLine = true,
            modifier = Modifier.testTag("customize_url_input")
        )
    }
}
