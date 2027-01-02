package com.example.core.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// Orbit MS Edge Mobile Inspired Dark Palette (Clean Charcoal Neutral — zero muddy blue washes)
val OrbitDarkBackground = Color(0xFF141517)
val OrbitDarkSurface = Color(0xFF1E1F23)
val OrbitDarkSurfaceVariant = Color(0xFF2A2B30)
val OrbitDarkSurfaceElevated = Color(0xFF34363C)
val OrbitDarkOnSurface = Color(0xFFF4F5F7)
val OrbitDarkOnSurfaceVariant = Color(0xFFB2B5BD)
val OrbitDarkOutline = Color(0xFF3D4047)
val OrbitDarkSolidStartBg = Color(0xFF1C1D20)

val OrbitCyan = Color(0xFF3AA0F3)
val OrbitOnCyan = Color(0xFF002440)
val OrbitCyanContainer = Color(0xFF143552)
val OrbitOnCyanContainer = Color(0xFFD6ECFF)

val OrbitIndigo = Color(0xFF818CF8)
val OrbitOnIndigo = Color(0xFF1E1B4B)
val OrbitIndigoContainer = Color(0xFF2D2A54)

val OrbitEmerald = Color(0xFF34D399)
val OrbitIncognitoPurple = Color(0xFFA78BFA)
val OrbitIncognitoSurface = Color(0xFF1C1A26)
val OrbitRoseError = Color(0xFFF87171)

// Orbit MS Edge Mobile Inspired Light Palette (Pure crisp white sheets/bars + cool neutral canvas)
val OrbitLightBackground = Color(0xFFF5F6F8)
val OrbitLightSurface = Color(0xFFFFFFFF)
val OrbitLightSurfaceVariant = Color(0xFFECEEF2)
val OrbitLightOnSurface = Color(0xFF2D3139)
val OrbitLightOnSurfaceVariant = Color(0xFF636873)
val OrbitLightOutline = Color(0xFFD5D8E0)
val OrbitLightSolidStartBg = Color(0xFFF5F6F8)

val OrbitLightPrimary = Color(0xFF0078D4)
val OrbitLightPrimaryContainer = Color(0xFFE7F2FC)
val OrbitLightOnPrimaryContainer = Color(0xFF004578)
val OrbitLightSecondary = Color(0xFF4F46E5)
val OrbitLightEmerald = Color(0xFF107C41)
val OrbitLightError = Color(0xFFD13438)

// Centralized Bottom Sheet, Dialog & Panel Tokens (clean neutral hierarchy, zero pastel floods)
val OrbitDarkSheetCanvas = Color(0xFF1F2024)
val OrbitDarkSheetPanel = Color(0xFF2A2B30)
val OrbitDarkSheetTile = Color(0xFF32343A)
val OrbitDarkSheetActiveFill = Color(0xFF363840)
val OrbitDarkSheetHairline = Color(0x18FFFFFF)
val OrbitDarkSheetTopHighlight = Color(0x1EFFFFFF)
val OrbitDarkSheetScrim = Color(0x9909090B)
val OrbitDarkSheetHandle = Color(0x40FFFFFF)
val OrbitDarkOnError = Color(0xFF3E0614)

val OrbitLightSheetCanvas = Color(0xFFFFFFFF)
val OrbitLightSheetPanel = Color(0xFFF4F5F7)
val OrbitLightSheetTile = Color(0xFFECEEF2)
val OrbitLightSheetActiveFill = Color(0xFFFFFFFF)
val OrbitLightSheetHairline = Color(0x142D3139)
val OrbitLightSheetTopHighlight = Color(0xFFFFFFFF)
val OrbitLightSheetScrim = Color(0x520F172A)
val OrbitLightSheetHandle = Color(0x292D3139)
val OrbitLightOnError = Color(0xFFFFFFFF)

// Semantic Tokens for Wallpaper Scrims, Start Page Badges & Indicators
val OrbitGradientIndigo = Color(0xFF6366F1)
val OrbitSpeedDialFallbackBg = Color(0xFF1E293B)
val OrbitSpeedDialDarkInk = Color(0xFF2D3139)
val OrbitLightDotInactive = Color(0xFFB4B8C2)
val OrbitWallpaperScrimTop = Color(0x26000000)
val OrbitWallpaperScrimMid = Color(0x3C000000)
val OrbitWallpaperScrimLow = Color(0x88141418)
val OrbitWallpaperScrimBottom = Color(0xAD141418)

const val DEFAULT_TAB_GROUP_COLOR_HEX = 0xFF0078D4L
const val DEFAULT_SANDBOX_COLOR_HEX = 0xFF38BDF8L
const val DEFAULT_NEUTRAL_FALLBACK_HEX = 0xFF636873L

object OrbitPresetHexes {
    const val Cobalt = 0xFF0078D4L
    const val Cyan = 0xFF38BDF8L
    const val Sky = 0xFF0EA5E9L
    const val Blue = 0xFF2563EBL
    const val Indigo = 0xFF6366F1L
    const val Violet = 0xFFA78BFAL
    const val Purple = 0xFF8B5CF6L
    const val Emerald = 0xFF10B981L
    const val Teal = 0xFF14B8A6L
    const val Amber = 0xFFF59E0BL
    const val DeepAmber = 0xFFD97706L
    const val Orange = 0xFFDE5833L
    const val Rose = 0xFFEC4899L
    const val Crimson = 0xFFF43F5EL
    const val Red = 0xFFEF4444L
    const val PinterestRed = 0xFFE60023L
}

val OrbitFaviconFallbackHexes: List<Long> = listOf(
    OrbitPresetHexes.Blue,
    OrbitPresetHexes.Sky,
    OrbitPresetHexes.Emerald,
    OrbitPresetHexes.Purple,
    OrbitPresetHexes.Amber,
    OrbitPresetHexes.Rose,
    OrbitPresetHexes.Red,
    OrbitPresetHexes.Teal,
    OrbitPresetHexes.Indigo,
    OrbitPresetHexes.DeepAmber
)

val OrbitTabGroupColors: List<Pair<String, Long>> = listOf(
    "Cobalt" to OrbitPresetHexes.Cobalt,
    "Emerald" to OrbitPresetHexes.Emerald,
    "Indigo" to OrbitPresetHexes.Indigo,
    "Amber" to OrbitPresetHexes.Amber,
    "Rose" to OrbitPresetHexes.Rose,
    "Teal" to OrbitPresetHexes.Teal
)

/**
 * Picks the higher-contrast foreground ink (`OrbitLightOnSurface` vs `Color.White`)
 * for an arbitrary solid swatch or badge background using WCAG relative luminance ratio.
 */
fun orbitContrastInkFor(background: Color): Color {
    val bgLum = background.luminance()
    val darkLum = OrbitLightOnSurface.luminance()
    val whiteLum = Color.White.luminance()
    val darkContrast = (maxOf(bgLum, darkLum) + 0.05f) / (minOf(bgLum, darkLum) + 0.05f)
    val whiteContrast = (maxOf(bgLum, whiteLum) + 0.05f) / (minOf(bgLum, whiteLum) + 0.05f)
    return if (darkContrast >= whiteContrast) OrbitLightOnSurface else Color.White
}

@Immutable
data class OrbitSurfacePalette(
    val isDark: Boolean,
    val canvas: Color,
    val panel: Color,
    val tile: Color,
    val hairline: Color,
    val topHighlight: Color,
    val scrim: Color,
    val handle: Color,
    val innerDivider: Color,
    val activeFill: Color,
    val activeBorder: Color
)

fun buildOrbitSurfacePalette(
    isDark: Boolean,
    primary: Color
): OrbitSurfacePalette = if (isDark) {
    OrbitSurfacePalette(
        isDark = true,
        canvas = OrbitDarkSheetCanvas,
        panel = OrbitDarkSheetPanel,
        tile = OrbitDarkSheetTile,
        hairline = OrbitDarkSheetHairline,
        topHighlight = OrbitDarkSheetTopHighlight,
        scrim = OrbitDarkSheetScrim,
        handle = OrbitDarkSheetHandle,
        innerDivider = OrbitDarkSheetHairline,
        activeFill = OrbitDarkSheetActiveFill,
        activeBorder = primary.copy(alpha = OrbitAlphas.ActiveBorderSoft)
    )
} else {
    OrbitSurfacePalette(
        isDark = false,
        canvas = OrbitLightSheetCanvas,
        panel = OrbitLightSheetPanel,
        tile = OrbitLightSheetTile,
        hairline = OrbitLightSheetHairline,
        topHighlight = OrbitLightSheetTopHighlight,
        scrim = OrbitLightSheetScrim,
        handle = OrbitLightSheetHandle,
        innerDivider = OrbitLightSheetHairline,
        activeFill = OrbitLightSheetActiveFill,
        activeBorder = primary.copy(alpha = OrbitAlphas.ActiveBorderSoft)
    )
}

@Immutable
data class OrbitReaderThemeColors(
    val background: Color,
    val surface: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val divider: Color,
    val accent: Color,
    val codeBackground: Color,
    val isDark: Boolean
)

val OrbitReaderLightColors = OrbitReaderThemeColors(
    background = Color(0xFFFAFAFA),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2328),
    onSurfaceMuted = Color(0xFF5E6672),
    divider = Color(0x1F1F2328),
    accent = Color(0xFF2D3139),
    codeBackground = Color(0xFFF0F2F5),
    isDark = false
)

val OrbitReaderSepiaColors = OrbitReaderThemeColors(
    background = Color(0xFFF4ECD8),
    surface = Color(0xFFEDE3CA),
    onSurface = Color(0xFF3A2F1F),
    onSurfaceMuted = Color(0xFF6B5B44),
    divider = Color(0x283A2F1F),
    accent = Color(0xFF5C4527),
    codeBackground = Color(0xFFE5D9BD),
    isDark = false
)

val OrbitReaderDarkColors = OrbitReaderThemeColors(
    background = Color(0xFF141518),
    surface = Color(0xFF1D1F24),
    onSurface = Color(0xFFE7E9EE),
    onSurfaceMuted = Color(0xFFA0A7B4),
    divider = Color(0x29FFFFFF),
    accent = Color(0xFFD5DAE3),
    codeBackground = Color(0xFF23262D),
    isDark = true
)


