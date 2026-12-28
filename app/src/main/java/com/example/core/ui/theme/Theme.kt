package com.example.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.luminance
import com.example.core.datastore.AppThemeMode

private val OrbitDarkColorScheme = darkColorScheme(
    primary = OrbitCyan,
    onPrimary = OrbitOnCyan,
    primaryContainer = OrbitCyanContainer,
    onPrimaryContainer = OrbitOnCyanContainer,
    secondary = OrbitIndigo,
    onSecondary = OrbitOnIndigo,
    secondaryContainer = OrbitIndigoContainer,
    onSecondaryContainer = OrbitDarkOnSurface,
    tertiary = OrbitEmerald,
    background = OrbitDarkBackground,
    onBackground = OrbitDarkOnSurface,
    surface = OrbitDarkSurface,
    onSurface = OrbitDarkOnSurface,
    surfaceVariant = OrbitDarkSurfaceVariant,
    onSurfaceVariant = OrbitDarkOnSurfaceVariant,
    surfaceContainerHigh = OrbitDarkSurfaceElevated,
    outline = OrbitDarkOutline,
    error = OrbitRoseError,
    onError = OrbitDarkOnError
)

private val OrbitLightColorScheme = lightColorScheme(
    primary = OrbitLightPrimary,
    onPrimary = OrbitLightSurface,
    primaryContainer = OrbitLightPrimaryContainer,
    onPrimaryContainer = OrbitLightOnPrimaryContainer,
    secondary = OrbitLightSecondary,
    onSecondary = OrbitLightSurface,
    tertiary = OrbitLightEmerald,
    background = OrbitLightBackground,
    onBackground = OrbitLightOnSurface,
    surface = OrbitLightSurface,
    onSurface = OrbitLightOnSurface,
    surfaceVariant = OrbitLightSurfaceVariant,
    onSurfaceVariant = OrbitLightOnSurfaceVariant,
    surfaceContainerHigh = OrbitLightSheetPanel,
    outline = OrbitLightOutline,
    error = OrbitLightError,
    onError = OrbitLightOnError
)

internal val LocalOrbitSurfacePalette = staticCompositionLocalOf<OrbitSurfacePalette?> { null }

/**
 * Single centralized entry point for all Orbit Browser UI theme tokens and property variables.
 */
object OrbitTheme {
    val colors: ColorScheme
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme

    val typography: Typography
        @Composable @ReadOnlyComposable get() = MaterialTheme.typography

    val shapes: Shapes
        @Composable @ReadOnlyComposable get() = MaterialTheme.shapes

    val palette: OrbitSurfacePalette
        @Composable @ReadOnlyComposable get() = LocalOrbitSurfacePalette.current
            ?: buildOrbitSurfacePalette(
                isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
                primary = MaterialTheme.colorScheme.primary
            )

    val spacing: OrbitSpacing = OrbitSpacing
    val radii: OrbitRadii = OrbitRadii
    val shapeTokens: OrbitShapeTokens = OrbitShapeTokens
    val sizes: OrbitSizes = OrbitSizes
    val borders: OrbitBorders = OrbitBorders
    val elevations: OrbitElevations = OrbitElevations
    val alphas: OrbitAlphas = OrbitAlphas
    val motion: OrbitMotion = OrbitMotion
    val fontSizes: OrbitFontSizes = OrbitFontSizes
    val textStyles: OrbitTextStyles = OrbitTextStyles
}

@Composable
fun isOrbitDarkTheme(themeMode: AppThemeMode): Boolean = when (themeMode) {
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun OrbitBrowserTheme(
    themeMode: AppThemeMode = AppThemeMode.LIGHT,
    isIncognito: Boolean = false,
    content: @Composable () -> Unit
) {
    val darkTheme = isOrbitDarkTheme(themeMode)
    val baseScheme = if (darkTheme) OrbitDarkColorScheme else OrbitLightColorScheme
    val colorScheme = if (isIncognito) {
        baseScheme.copy(
            primary = OrbitIncognitoPurple,
            surface = if (darkTheme) OrbitIncognitoSurface else baseScheme.surface,
            primaryContainer = OrbitIndigoContainer,
            onPrimaryContainer = OrbitDarkOnSurface
        )
    } else {
        baseScheme
    }
    val surfacePalette = remember(darkTheme, colorScheme.primary) {
        buildOrbitSurfacePalette(isDark = darkTheme, primary = colorScheme.primary)
    }

    OrbitSystemBarsEffect(darkTheme = darkTheme)

    CompositionLocalProvider(LocalOrbitSurfacePalette provides surfacePalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = OrbitTypography,
            shapes = OrbitShapes,
            content = content
        )
    }
}
