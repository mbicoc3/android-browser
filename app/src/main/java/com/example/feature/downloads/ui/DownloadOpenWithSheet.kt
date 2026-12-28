package com.example.feature.downloads.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.example.R
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetHairlineDivider
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitSheetPanel
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme
import com.example.feature.downloads.engine.DownloadOpenAppOption
import com.example.feature.downloads.engine.PreparedDownloadFile

@Composable
fun DownloadOpenWithSheet(
    file: PreparedDownloadFile,
    apps: List<DownloadOpenAppOption>,
    onSelectApp: (DownloadOpenAppOption) -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("download_open_with_sheet"),
        bottomPadding = OrbitSpacing.lg
    ) {
        OrbitSheetHeader(
            title = stringResource(R.string.downloads_open_with_title),
            subtitle = file.displayName,
            icon = if (file.isApk) Icons.Outlined.Android else Icons.AutoMirrored.Outlined.OpenInNew
        )

        if (file.isApk) {
            OrbitSheetPanel {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.ten),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = OrbitTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.downloads_open_apk_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = OrbitTheme.colors.onSurfaceVariant
                    )
                }
            }
        }

        OrbitSheetPanel {
            Column(modifier = Modifier.fillMaxWidth()) {
                apps.forEachIndexed { index, app ->
                    DownloadOpenAppRow(
                        app = app,
                        onClick = { onSelectApp(app) }
                    )
                    if (index < apps.lastIndex) {
                        OrbitSheetHairlineDivider(insetStart = true)
                    }
                }
            }
        }

        OrbitSecondaryButton(
            text = stringResource(R.string.downloads_share),
            icon = Icons.Outlined.Share,
            onClick = onShare,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = OrbitSpacing.touchTargetMin)
                .testTag("download_open_with_share_button")
        )
    }
}

@Composable
private fun DownloadOpenAppRow(
    app: DownloadOpenAppOption,
    onClick: () -> Unit
) {
    val iconBitmap = remember(app.packageName, app.activityName) {
        runCatching {
            app.icon?.toBitmap(width = 96, height = 96)?.asImageBitmap()
        }.getOrNull()
    }

    Surface(
        onClick = onClick,
        color = OrbitTheme.colors.surface.copy(alpha = 0f),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .testTag("download_open_app_${app.packageName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.md, vertical = OrbitSpacing.ten),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = app.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(36.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = app.label,
                        tint = OrbitTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(OrbitSpacing.md))
            Text(
                text = app.label,
                style = MaterialTheme.typography.titleSmall,
                color = OrbitTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (app.isDefault) {
                Spacer(modifier = Modifier.width(OrbitSpacing.sm))
                OrbitBadgeChip(text = stringResource(R.string.downloads_open_default_badge))
            }
        }
    }
}
