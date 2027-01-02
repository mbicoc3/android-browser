package com.example.feature.browser.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.DEFAULT_START_WALLPAPER_URL
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.datastore.StartBackgroundMode
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSelectableOptionCard
import com.example.core.ui.components.OrbitSheetSecondaryButton
import com.example.core.ui.components.OrbitSheetSegmentPill
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitDarkOnSurfaceVariant
import com.example.core.ui.theme.OrbitDarkOutline
import com.example.core.ui.theme.OrbitDarkSolidStartBg
import com.example.core.ui.theme.OrbitDarkSurface
import com.example.core.ui.theme.OrbitLightOnSurface
import com.example.core.ui.theme.OrbitLightOnSurfaceVariant
import com.example.core.ui.theme.OrbitLightOutline
import com.example.core.ui.theme.OrbitLightSolidStartBg
import com.example.core.ui.theme.OrbitLightSurface
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitWallpaperScrimBottom
import com.example.core.ui.theme.OrbitWallpaperScrimLow
import com.example.core.ui.theme.OrbitWallpaperScrimMid
import com.example.core.ui.theme.OrbitWallpaperScrimTop
import com.example.core.ui.theme.isOrbitDarkTheme

@Composable
fun HomeCustomizeScreen(
    themeMode: AppThemeMode,
    backgroundMode: StartBackgroundMode,
    wallpaperUri: String,
    recentWallpapers: List<String> = emptyList(),
    onThemeModeSelected: (AppThemeMode) -> Unit,
    onBackgroundModeSelected: (StartBackgroundMode) -> Unit,
    onWallpaperUriSelected: (String) -> Unit,
    onRemoveRecentWallpaper: (String) -> Unit = {},
    onClearRecentWallpapers: () -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var showImageUrlDialog by remember { mutableStateOf(false) }
    var adjustInput by remember { mutableStateOf<WallpaperAdjustInput?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            adjustInput = WallpaperAdjustInput.LocalUri(uri)
        }
    }

    Scaffold(
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.customize_title),
                onBackClick = onBack
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .testTag("customize_list"),
                contentPadding = PaddingValues(
                    horizontal = OrbitSpacing.md,
                    vertical = OrbitSpacing.sm
                ),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.md)
            ) {
                item(key = "preview") {
                    StartWallpaperPreviewCard(
                        themeMode = themeMode,
                        backgroundMode = backgroundMode,
                        wallpaperUri = wallpaperUri,
                        modifier = Modifier.testTag("customize_preview_card")
                    )
                }

                item(key = "theme") {
                    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                        OrbitSectionHeader(title = stringResource(R.string.customize_theme_section))
                        OrbitSurfaceCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = OrbitSpacing.sm, vertical = OrbitSpacing.xxs),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppThemeMode.entries.forEach { mode ->
                                    val icon = when (mode) {
                                        AppThemeMode.LIGHT -> Icons.Outlined.LightMode
                                        AppThemeMode.DARK -> Icons.Outlined.DarkMode
                                        AppThemeMode.SYSTEM -> Icons.Outlined.SettingsBrightness
                                    }
                                    OrbitSheetSegmentPill(
                                        label = mode.displayName,
                                        leadingIcon = icon,
                                        selected = themeMode == mode,
                                        onClick = { onThemeModeSelected(mode) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("customize_theme_${mode.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "background_controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
                        OrbitSectionHeader(title = stringResource(R.string.customize_background_section))
                        OrbitSurfaceCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(OrbitSpacing.md),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OrbitSelectableOptionCard(
                                        title = stringResource(R.string.customize_bg_solid),
                                        icon = Icons.Outlined.FormatColorFill,
                                        selected = backgroundMode == StartBackgroundMode.SOLID,
                                        onClick = { onBackgroundModeSelected(StartBackgroundMode.SOLID) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("customize_bg_solid")
                                    )
                                    OrbitSelectableOptionCard(
                                        title = stringResource(R.string.customize_bg_image),
                                        icon = Icons.Outlined.Image,
                                        selected = backgroundMode == StartBackgroundMode.IMAGE,
                                        onClick = { onBackgroundModeSelected(StartBackgroundMode.IMAGE) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("customize_bg_image")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OrbitSheetSecondaryButton(
                                        text = stringResource(R.string.customize_pick_local_image),
                                        icon = Icons.Outlined.Image,
                                        onClick = {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("customize_pick_wallpaper")
                                    )
                                    OrbitSheetSecondaryButton(
                                        text = stringResource(R.string.customize_url_label),
                                        icon = Icons.Outlined.Link,
                                        onClick = { showImageUrlDialog = true },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("customize_image_url_button")
                                    )
                                    val hasCustomBackground = backgroundMode != StartBackgroundMode.IMAGE ||
                                        (wallpaperUri.isNotBlank() && wallpaperUri != DEFAULT_START_WALLPAPER_URL)
                                    if (hasCustomBackground) {
                                        OrbitGhostButton(
                                            text = stringResource(R.string.wallpaper_adjust_reset),
                                            icon = Icons.Outlined.Refresh,
                                            onClick = {
                                                if (backgroundMode != StartBackgroundMode.IMAGE) {
                                                    onBackgroundModeSelected(StartBackgroundMode.IMAGE)
                                                }
                                                onWallpaperUriSelected("")
                                            },
                                            modifier = Modifier.testTag("customize_reset_wallpaper")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "recent_wallpapers") {
                    RecentWallpapersSection(
                        recentWallpapers = recentWallpapers,
                        activeWallpaperUri = wallpaperUri,
                        backgroundMode = backgroundMode,
                        onSelectRecent = onWallpaperUriSelected,
                        onRemoveRecent = onRemoveRecentWallpaper,
                        onClearAll = onClearRecentWallpapers
                    )
                }

                item(key = "builtin_wallpapers") {
                    BuiltInWallpapersSection(
                        activeWallpaperUri = wallpaperUri,
                        backgroundMode = backgroundMode,
                        useGrid = true,
                        onSelectPreset = { preset ->
                            onWallpaperUriSelected(preset.imageUrl)
                        }
                    )
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(OrbitSpacing.md))
                }
            }
        }
    }

    if (showImageUrlDialog) {
        SetWallpaperUrlDialog(
            initialUrl = wallpaperUri,
            onDismiss = { showImageUrlDialog = false },
            onApplyDirectUrl = { newUrl ->
                showImageUrlDialog = false
                onWallpaperUriSelected(newUrl)
            },
            onCropUrl = { newUrl ->
                showImageUrlDialog = false
                adjustInput = WallpaperAdjustInput.WebUrl(newUrl)
            }
        )
    }

    adjustInput?.let { pendingInput ->
        WallpaperAdjustDialog(
            input = pendingInput,
            onSaved = { savedPath ->
                adjustInput = null
                onWallpaperUriSelected(savedPath)
            },
            onDismiss = { adjustInput = null }
        )
    }
}

@Composable
private fun StartWallpaperPreviewCard(
    themeMode: AppThemeMode,
    backgroundMode: StartBackgroundMode,
    wallpaperUri: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val isDark = isOrbitDarkTheme(themeMode)
    val target = remember(wallpaperUri) { wallpaperUri.ifBlank { DEFAULT_START_WALLPAPER_URL } }
    val resolvedData = com.example.core.ui.components.rememberResolvedWallpaperModel(
        wallpaperUri = target,
        fallbackModel = DEFAULT_START_WALLPAPER_URL
    )
    val resolvedModel = remember(resolvedData, target, context) {
        resolvedData?.let { data ->
            ImageRequest.Builder(context)
                .data(data)
                .diskCachePolicy(if (target.startsWith("/")) CachePolicy.ENABLED else CachePolicy.DISABLED)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .crossfade(OrbitMotion.StandardMs)
                .build()
        }
    }

    Surface(
        shape = OrbitShapeTokens.GroupCard,
        border = BorderStroke(OrbitBorders.Standard, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        color = if (isDark) OrbitDarkSolidStartBg else OrbitLightSolidStartBg,
        modifier = modifier
            .fillMaxWidth()
            .height(148.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (backgroundMode == StartBackgroundMode.IMAGE) {
                if (resolvedModel != null) {
                    AsyncImage(
                        model = resolvedModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to OrbitWallpaperScrimTop,
                                0.48f to OrbitWallpaperScrimMid,
                                0.78f to OrbitWallpaperScrimLow,
                                1.0f to OrbitWallpaperScrimBottom
                            )
                        )
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = OrbitSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = OrbitShapeTokens.Pill,
                    color = (if (isDark) OrbitDarkSurface else OrbitLightSurface).copy(alpha = 0.94f),
                    border = BorderStroke(
                        OrbitBorders.Hairline,
                        if (isDark) OrbitDarkOutline.copy(alpha = 0.7f) else OrbitLightOutline
                    ),
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .height(34.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = if (isDark) OrbitDarkOnSurfaceVariant else OrbitLightOnSurfaceVariant,
                            modifier = Modifier.size(OrbitSizes.IconCompact)
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .size(OrbitSizes.IconBoxMedium)
                                .clip(OrbitShapeTokens.Chip)
                                .background(
                                    if (backgroundMode == StartBackgroundMode.IMAGE || isDark) {
                                        Color.White.copy(alpha = 0.24f)
                                    } else {
                                        OrbitLightOnSurfaceVariant.copy(alpha = 0.14f)
                                    }
                                )
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(width = 16.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(
                            if (backgroundMode == StartBackgroundMode.IMAGE || isDark) {
                                Color.White.copy(alpha = 0.78f)
                            } else {
                                OrbitLightOnSurface
                            }
                        )
                )
            }
        }
    }
}
