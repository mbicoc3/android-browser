package com.example.core.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Reusable horizontal paged grid slider (inspired by Microsoft Edge's compact bottom-sheet menu)
 * for effortless one-handed browsing of actions without category clutter or tall scrolling sheets.
 */
@Composable
fun <T> OrbitPagedActionSlider(
    items: List<T>,
    modifier: Modifier = Modifier,
    columns: Int = 4,
    rowsPerPage: Int = 2,
    rowHeight: Dp = 70.dp,
    rowSpacing: Dp = 6.dp,
    columnSpacing: Dp = 6.dp,
    pagerTestTag: String = "orbit_paged_slider",
    dotTestTagPrefix: String = "orbit_slider_dot_",
    itemKey: ((T) -> Any)? = null,
    itemContent: @Composable (item: T, modifier: Modifier) -> Unit
) {
    val safeColumns = columns.coerceAtLeast(1)
    val safeRows = rowsPerPage.coerceAtLeast(1)
    val pageCapacity = safeColumns * safeRows
    val pages = remember(items, pageCapacity) {
        if (items.isEmpty()) emptyList() else items.chunked(pageCapacity)
    }
    if (pages.isEmpty()) return

    val pagerState = rememberPagerState(pageCount = { pages.size })
    val coroutineScope = rememberCoroutineScope()
    val effectiveRows = if (pages.size == 1) {
        ((items.size + safeColumns - 1) / safeColumns).coerceIn(1, safeRows)
    } else {
        safeRows
    }
    val uniformPagerHeight = (rowHeight * effectiveRows) + (rowSpacing * (effectiveRows - 1))

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = (pages.size - 1).coerceIn(1, 3),
            pageSpacing = 10.dp,
            key = { pageIndex -> pageIndex },
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .height(uniformPagerHeight)
                .testTag(pagerTestTag)
        ) { pageIndex ->
            val pageItems = pages[pageIndex]
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${pagerTestTag}_page_$pageIndex"),
                verticalArrangement = Arrangement.spacedBy(rowSpacing)
            ) {
                pageItems.chunked(safeColumns).forEach { rowItems ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rowHeight),
                        horizontalArrangement = Arrangement.spacedBy(columnSpacing),
                        verticalAlignment = Alignment.Top
                    ) {
                        rowItems.forEach { item ->
                            val itemMod = if (itemKey != null) {
                                Modifier.weight(1f)
                            } else {
                                Modifier.weight(1f)
                            }
                            itemContent(item, itemMod)
                        }
                        repeat(safeColumns - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (pages.size > 1) {
            Spacer(modifier = Modifier.height(6.dp))
            OrbitPagerDots(
                pagerState = pagerState,
                pageCount = pages.size,
                dotTestTagPrefix = dotTestTagPrefix,
                onSelectPage = { target ->
                    coroutineScope.launch { pagerState.animateScrollToPage(target) }
                }
            )
        }
    }
}

/**
 * Reusable animated capsule-dot indicator bar synchronized with a [PagerState].
 */
@Composable
fun OrbitPagerDots(
    pagerState: PagerState,
    pageCount: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    dotTestTagPrefix: String = "orbit_slider_dot_",
    activeColor: Color = MaterialTheme.colorScheme.onSurface,
    inactiveColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.34f)
) {
    if (pageCount <= 1) return
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(pageCount) { index ->
            val active = pagerState.currentPage == index
            val width by animateDpAsState(
                targetValue = if (active) 18.dp else 6.dp,
                animationSpec = tween(180),
                label = "orbit_dot_width"
            )
            val color by animateColorAsState(
                targetValue = if (active) activeColor else inactiveColor,
                animationSpec = tween(180),
                label = "orbit_dot_color"
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSelectPage(index) }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { contentDescription = "Page ${index + 1} of $pageCount" }
                    .testTag("${dotTestTagPrefix}$index"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = width, height = 6.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
    }
}
