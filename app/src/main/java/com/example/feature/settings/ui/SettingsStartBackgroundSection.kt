package com.example.feature.settings.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.datastore.DEFAULT_START_WALLPAPER_URL
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.isBuiltInWallpaperUrl
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.ui.RecentWallpapersSection
import com.example.feature.browser.ui.SetWallpaperUrlDialog
import com.example.feature.browser.ui.WallpaperAdjustDialog
import com.example.feature.browser.ui.WallpaperAdjustInput
import java.io.File

@Composable
internal fun SettingsStartBackgroundSection(
    prefs: BrowserPreferences,
    onSetStartBackgroundMode: (StartBackgroundMode) -> Unit,
    onApplyWallpaperUrlOrPreset: (String) -> Unit,
    onApplySavedExternalWallpaper: (String) -> Unit,
    onRemoveRecentWallpaper: (String) -> Unit,
    onClearRecentWallpapers: () -> Unit,
    onResetWallpaperToDefault: () -> Unit,
    onReportStatusMessage: (String) -> Unit
) {
    var adjustInput by remember { mutableStateOf<WallpaperAdjustInput?>(null) }
    var showImageUrlDialog by remember { mutableStateOf(false) }
    val wallpaperPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            adjustInput = WallpaperAdjustInput.LocalUri(uri)
        }
    }

    val localWallpaper = remember(prefs.startWallpaperUri) {
        if (prefs.startWallpaperUri.startsWith("/")) {
            File(prefs.startWallpaperUri).takeIf { it.exists() }
        } else null
    }
    OrbitSurfaceCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Text(
                text = when {
                    prefs.startBackgroundMode == StartBackgroundMode.SOLID ->
                        "Solid Color"
                    localWallpaper != null ->
                        "Custom Image (${FormatUtils.formatByteSize(localWallpaper.length())})"
                    prefs.startWallpaperUri == DEFAULT_START_WALLPAPER_URL ->
                        "Default Image"
                    else ->
                        if (isBuiltInWallpaperUrl(prefs.startWallpaperUri)) "Built-in Image" else "Custom Image URL"
                },
                style = MaterialTheme.typography.titleSmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
            ) {
                OrbitSecondaryButton(
                    text = "Solid",
                    icon = Icons.Outlined.FormatColorFill,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    onClick = { onSetStartBackgroundMode(StartBackgroundMode.SOLID) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_bg_solid_button")
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.customize_pick_local_image),
                    icon = Icons.Outlined.Image,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    onClick = {
                        wallpaperPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_bg_local_button")
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.customize_url_label),
                    icon = Icons.Outlined.Link,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    onClick = { showImageUrlDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_bg_url_button")
                )
            }
            RecentWallpapersSection(
                recentWallpapers = prefs.recentWallpapers,
                activeWallpaperUri = prefs.startWallpaperUri,
                backgroundMode = prefs.startBackgroundMode,
                onSelectRecent = onApplyWallpaperUrlOrPreset,
                onRemoveRecent = onRemoveRecentWallpaper,
                onClearAll = onClearRecentWallpapers
            )
            val hasCustomBackground =
                prefs.startBackgroundMode != StartBackgroundMode.IMAGE ||
                    (prefs.startWallpaperUri.isNotBlank() &&
                        prefs.startWallpaperUri != DEFAULT_START_WALLPAPER_URL)
            if (hasCustomBackground) {
                OrbitSecondaryButton(
                    text = "Reset Default",
                    icon = Icons.Outlined.Refresh,
                    onClick = onResetWallpaperToDefault,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_bg_reset_button")
                )
            }
        }
    }

    if (showImageUrlDialog) {
        SetWallpaperUrlDialog(
            initialUrl = prefs.startWallpaperUri,
            onDismiss = { showImageUrlDialog = false },
            onApplyDirectUrl = { newUrl ->
                showImageUrlDialog = false
                onApplyWallpaperUrlOrPreset(newUrl)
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
                onApplySavedExternalWallpaper(savedPath)
            },
            onError = { msg -> onReportStatusMessage(msg) },
            onDismiss = { adjustInput = null }
        )
    }
}
