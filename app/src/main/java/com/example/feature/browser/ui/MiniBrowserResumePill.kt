package com.example.feature.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitTextStyles
import com.example.feature.browser.model.MiniBrowserUiState

/**
 * Compact floating pill anchored above the bottom bar whenever a Mini Browser session is
 * active and minimized, giving users effortless 1-tap multitasking resume or dismissal.
 */
@Composable
internal fun MiniBrowserResumePill(
    miniState: MiniBrowserUiState,
    onResume: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visible = miniState.hasActiveSession && !miniState.isSheetVisible && !UrlUtils.isStartPage(miniState.url)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        val palette = rememberOrbitSurfacePalette()
        val accent = if (miniState.isIncognito) OrbitIncognitoPurple else MaterialTheme.colorScheme.primary
        val host = UrlUtils.extractHost(miniState.url).ifBlank { stringResource(R.string.mini_browser_title) }
        val title = miniState.title.takeIf { it.isNotBlank() && it != "Mini Browser" } ?: host

        val borderColor = if (miniState.isIncognito) {
            OrbitIncognitoPurple.copy(alpha = 0.42f)
        } else {
            palette.hairline
        }
        val showHostSubtitle = !title.equals(host, ignoreCase = true)

        Surface(
            shape = CircleShape,
            color = palette.canvas.copy(alpha = 0.96f),
            border = BorderStroke(OrbitBorders.Hairline, borderColor),
            tonalElevation = OrbitElevations.None,
            shadowElevation = OrbitElevations.Popup,
            modifier = Modifier
                .widthIn(max = 264.dp)
                .testTag("mini_browser_resume_pill")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(CircleShape)
                        .clickable(onClick = onResume)
                        .padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 4.dp)
                        .testTag("mini_browser_resume_pill_open")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                if (miniState.isIncognito) accent.copy(alpha = 0.14f)
                                else palette.tile
                            )
                    ) {
                        if (miniState.isLoading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = accent,
                                modifier = Modifier.size(14.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (miniState.isIncognito) {
                                    Icons.Outlined.Security
                                } else {
                                    Icons.Outlined.PictureInPictureAlt
                                },
                                contentDescription = stringResource(R.string.mini_browser_resume_chip_desc),
                                tint = if (miniState.isIncognito) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    Column(
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.widthIn(max = 154.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (showHostSubtitle) {
                            Text(
                                text = host,
                                style = OrbitTextStyles.MonoCaption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("mini_browser_resume_pill_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.mini_browser_close_end),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}
