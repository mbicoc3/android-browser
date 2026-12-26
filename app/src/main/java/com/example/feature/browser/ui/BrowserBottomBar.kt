package com.example.feature.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.TabGroupModel
import kotlin.math.abs

@Composable
internal fun BrowserBottomChromeSection(
    activeTab: BrowserTabModel?,
    activeGroup: TabGroupModel?,
    activeGroupTabs: List<BrowserTabModel>,
    tabsCount: Int,
    isStartPage: Boolean,
    isLightSolidStart: Boolean,
    onSelectGroupTab: (String) -> Unit,
    onNewTabInGroup: (TabGroupModel) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNewTab: () -> Unit,
    onGoHome: () -> Unit,
    onOpenTabs: () -> Unit,
    onNewIncognitoTab: () -> Unit,
    onSwitchTab: (Int) -> Unit,
    onOpenTools: () -> Unit
) {
    val hasGroupBar = activeGroup != null && activeGroupTabs.isNotEmpty() && activeTab != null
    Column(modifier = Modifier.fillMaxWidth()) {
        if (hasGroupBar) {
            BrowserGroupBar(
                group = activeGroup,
                groupTabs = activeGroupTabs,
                activeTabId = activeTab.id,
                onSelectTab = onSelectGroupTab,
                onNewTabInGroup = { onNewTabInGroup(activeGroup) },
                onOpenTabs = onOpenTabs
            )
        }
        BrowserBottomBar(
            canGoBack = if (isStartPage) activeTab?.backToWebUrl != null else true,
            canGoForward = if (isStartPage) {
                activeTab?.forwardToWebUrl != null
            } else {
                activeTab?.canGoForward == true || activeTab?.forwardToStartPage == true
            },
            tabsCount = tabsCount,
            isIncognito = activeTab?.isIncognito == true,
            isStartPage = isStartPage,
            isLightSolidStart = isLightSolidStart,
            showTopDivider = !hasGroupBar,
            onBack = onBack,
            onForward = onForward,
            onNewTab = onNewTab,
            onGoHome = onGoHome,
            onOpenTabs = onOpenTabs,
            onNewIncognitoTab = onNewIncognitoTab,
            onSwitchTab = onSwitchTab,
            onOpenTools = onOpenTools
        )
    }
}

@Composable
fun BrowserBottomBar(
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
    onNewIncognitoTab: () -> Unit,
    onSwitchTab: (Int) -> Unit,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier,
    showTopDivider: Boolean = true
) {
    val palette = rememberOrbitSurfacePalette()
    val barColor = if (isStartPage) Color.Transparent else MaterialTheme.colorScheme.surface
    val iconColor = when {
        isStartPage && isLightSolidStart -> MaterialTheme.colorScheme.onBackground
        isStartPage -> Color.White
        else -> MaterialTheme.colorScheme.onSurface
    }
    val disabledColor = iconColor.copy(alpha = 0.35f)
    val haptic = LocalHapticFeedback.current
    val currentTabsCount by rememberUpdatedState(tabsCount)
    val currentOnOpenTools by rememberUpdatedState(onOpenTools)
    val currentOnSwitchTab by rememberUpdatedState(onSwitchTab)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                val swipeUpThresholdPx = 22.dp.toPx()
                val swipeHorizThresholdPx = 30.dp.toPx()
                val flickMinDragPx = 16.dp.toPx()
                val flickVelocityPx = 300.dp.toPx()
                val velocityTracker = VelocityTracker()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    velocityTracker.resetTracking()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var shouldDrain = false
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1) {
                            shouldDrain = true
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (change == null || change.isConsumed) break

                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y

                        if (!change.pressed) {
                            val velocity = velocityTracker.calculateVelocity()
                            val vx = velocity.x
                            val vy = velocity.y
                            if ((dy <= -swipeUpThresholdPx || (dy <= -flickMinDragPx && vy <= -flickVelocityPx)) &&
                                abs(dy) > abs(dx) * 1.15f
                            ) {
                                change.consume()
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnOpenTools()
                            } else if (currentTabsCount > 1 &&
                                (abs(dx) >= swipeHorizThresholdPx ||
                                    (abs(dx) >= flickMinDragPx && abs(vx) >= flickVelocityPx && (dx * vx) > 0f)) &&
                                abs(dx) > abs(dy) * 1.15f
                            ) {
                                change.consume()
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnSwitchTab(if (dx < 0f) 1 else -1)
                            }
                            break
                        }

                        if (dy <= -swipeUpThresholdPx && abs(dy) > abs(dx) * 1.15f) {
                            change.consume()
                            shouldDrain = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnOpenTools()
                            break
                        }

                        if (currentTabsCount > 1 &&
                            abs(dx) >= swipeHorizThresholdPx &&
                            abs(dx) > abs(dy) * 1.15f
                        ) {
                            change.consume()
                            shouldDrain = true
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnSwitchTab(if (dx < 0f) 1 else -1)
                            break
                        }
                    }
                    if (shouldDrain) {
                        while (true) {
                            val drain = awaitPointerEvent()
                            drain.changes.forEach { it.consume() }
                            if (drain.changes.none { it.pressed }) break
                        }
                    }
                }
            },
        color = barColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            if (!isStartPage && showTopDivider) {
                HorizontalDivider(thickness = 0.6.dp, color = palette.hairline)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 24.dp, height = 2.5.dp)
                        .clip(CircleShape)
                        .background(iconColor.copy(alpha = 0.18f))
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = OrbitSpacing.sm),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    enabled = canGoBack,
                    modifier = Modifier.testTag("bottom_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = if (canGoBack) iconColor else disabledColor
                    )
                }
                IconButton(
                    onClick = onForward,
                    enabled = canGoForward,
                    modifier = Modifier.testTag("bottom_forward_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = stringResource(R.string.action_forward),
                        tint = if (canGoForward) iconColor else disabledColor
                    )
                }
                BottomNewTabHomeButton(
                    isStartPage = isStartPage,
                    iconColor = iconColor,
                    onNewTab = onNewTab,
                    onGoHome = onGoHome
                )
                BottomTabSwitchButton(
                    tabsCount = tabsCount,
                    isIncognito = isIncognito,
                    iconColor = iconColor,
                    onOpenTabs = onOpenTabs,
                    onNewIncognitoTab = onNewIncognitoTab,
                    onSwitchTab = onSwitchTab,
                    onOpenTools = onOpenTools
                )
                IconButton(
                    onClick = onOpenTools,
                    modifier = Modifier.testTag("bottom_tools_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Menu,
                        contentDescription = stringResource(R.string.action_tools),
                        tint = iconColor
                    )
                }
            }
        }
    }
}
