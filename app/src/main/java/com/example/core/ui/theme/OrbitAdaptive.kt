package com.example.core.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 WindowSizeClass buckets derived dynamically from available container
 * dimensions (BoxWithConstraints), so split-screen, foldables, rotation, and DeX
 * adapt accurately without relying on hardcoded screen sizes.
 */
enum class OrbitWidthSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

enum class OrbitHeightSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

@Immutable
data class OrbitWindowInfo(
    val widthSizeClass: OrbitWidthSizeClass,
    val heightSizeClass: OrbitHeightSizeClass,
    val maxWidth: Dp,
    val maxHeight: Dp
) {
    val isLandscape: Boolean
        get() = maxWidth > maxHeight

    val isCompactHeight: Boolean
        get() = heightSizeClass == OrbitHeightSizeClass.COMPACT

    val useNavigationRail: Boolean
        get() = widthSizeClass != OrbitWidthSizeClass.COMPACT

    val useTwoPaneLayout: Boolean
        get() = maxWidth >= 700.dp

    val speedDialColumns: Int
        get() = when {
            maxWidth >= 900.dp -> 7
            maxWidth >= 600.dp -> 6
            else -> 5
        }
}

fun computeOrbitWindowInfo(maxWidth: Dp, maxHeight: Dp): OrbitWindowInfo {
    val widthClass = when {
        maxWidth < 600.dp -> OrbitWidthSizeClass.COMPACT
        maxWidth < 840.dp -> OrbitWidthSizeClass.MEDIUM
        else -> OrbitWidthSizeClass.EXPANDED
    }
    val heightClass = when {
        maxHeight < 480.dp -> OrbitHeightSizeClass.COMPACT
        maxHeight < 900.dp -> OrbitHeightSizeClass.MEDIUM
        else -> OrbitHeightSizeClass.EXPANDED
    }
    return OrbitWindowInfo(
        widthSizeClass = widthClass,
        heightSizeClass = heightClass,
        maxWidth = maxWidth,
        maxHeight = maxHeight
    )
}

val LocalOrbitWindowInfo = staticCompositionLocalOf {
    computeOrbitWindowInfo(maxWidth = 390.dp, maxHeight = 844.dp)
}

/**
 * Measures the actual available window/container size via [BoxWithConstraints] and
 * provides [LocalOrbitWindowInfo] down the Compose hierarchy.
 */
@Composable
fun ProvideOrbitWindowInfo(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val windowInfo = remember(maxWidth, maxHeight) {
            computeOrbitWindowInfo(maxWidth = maxWidth, maxHeight = maxHeight)
        }
        CompositionLocalProvider(LocalOrbitWindowInfo provides windowInfo) {
            content()
        }
    }
}

/**
 * Centers readable single-pane content on Medium/Expanded screens so lists and forms
 * never stretch awkwardly across tablets, foldables, or desktop windows.
 */
@Composable
fun OrbitAdaptiveContainer(
    modifier: Modifier = Modifier,
    maxContentWidth: Dp = 760.dp,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxContentWidth)
                .fillMaxSize()
        ) {
            content()
        }
    }
}
