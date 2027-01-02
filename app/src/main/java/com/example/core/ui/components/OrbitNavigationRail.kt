package com.example.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing

/**
 * Side navigation rail used automatically on Medium/Expanded widths (>= 600.dp),
 * including landscape phones, unfolded foldables, tablets, and ChromeOS/DeX windows.
 * Keeps full vertical viewport height available for web content and safely respects
 * display cutouts, status bars, and gesture navigation bars.
 */
@Composable
fun OrbitBrowserNavigationRail(
    canGoBack: Boolean,
    canGoForward: Boolean,
    tabsCount: Int,
    isIncognito: Boolean,
    isStartPage: Boolean,
    isLightSolidStart: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNewTab: () -> Unit,
    onGoHome: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberOrbitSurfacePalette()
    val railBg = if (isStartPage) {
        if (isLightSolidStart) MaterialTheme.colorScheme.surface else Color.Black.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val iconTint = when {
        isStartPage && isLightSolidStart -> MaterialTheme.colorScheme.onSurface
        isStartPage -> Color.White
        else -> MaterialTheme.colorScheme.onSurface
    }
    val disabledTint = iconTint.copy(alpha = 0.35f)
    val badgeBorder = if (isIncognito) OrbitIncognitoPurple else iconTint.copy(alpha = 0.72f)
    val countLabel = if (tabsCount > 99) "99+" else tabsCount.coerceAtLeast(1).toString()

    Row(
        modifier = modifier
            .fillMaxHeight()
            .testTag("orbit_navigation_rail")
    ) {
        Surface(
            color = railBg,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxHeight()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .width(58.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = OrbitSpacing.xs),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
            ) {
                IconButton(
                    onClick = onBack,
                    enabled = canGoBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("rail_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = if (canGoBack) iconTint else disabledTint
                    )
                }

                IconButton(
                    onClick = onForward,
                    enabled = canGoForward,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("rail_forward_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = stringResource(R.string.action_forward),
                        tint = if (canGoForward) iconTint else disabledTint
                    )
                }

                IconButton(
                    onClick = if (isStartPage) onNewTab else onGoHome,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("rail_home_new_tab_button")
                ) {
                    Icon(
                        imageVector = if (isStartPage) Icons.Outlined.Add else Icons.Outlined.Home,
                        contentDescription = stringResource(
                            if (isStartPage) R.string.tabs_new else R.string.action_home
                        ),
                        tint = iconTint
                    )
                }

                IconButton(
                    onClick = onOpenTabs,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("rail_tabs_button")
                ) {
                    Surface(
                        modifier = Modifier.size(24.dp),
                        shape = OrbitShapeTokens.Tiny,
                        color = Color.Transparent,
                        border = BorderStroke(1.6.dp, badgeBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = countLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = if (countLabel.length >= 3) 8.5.sp else 11.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = if (isIncognito) OrbitIncognitoPurple else iconTint,
                                maxLines = 1
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenTools,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("rail_tools_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Menu,
                        contentDescription = stringResource(R.string.action_tools),
                        tint = iconTint
                    )
                }

                Spacer(modifier = Modifier.size(2.dp))
            }
        }

        if (!isStartPage) {
            VerticalDivider(
                thickness = OrbitBorders.Divider,
                color = palette.hairline,
                modifier = Modifier.fillMaxHeight()
            )
        }
    }
}

/**
 * Reusable category selector row for two-pane List-Detail screens (e.g. Settings on tablets).
 */
@Composable
fun OrbitCategoryRailItem(
    title: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    val contentTint = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(OrbitShapeTokens.Pill)
            .clickable(onClick = onClick),
        shape = OrbitShapeTokens.Pill,
        color = bg
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.sm, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentTint,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
