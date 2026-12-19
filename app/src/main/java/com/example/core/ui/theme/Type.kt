package com.example.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val PlusJakartaSansFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium)
)

object OrbitFontSizes {
    val Micro = 10.sp
    val CaptionCompact = 10.5.sp
    val Caption = 11.sp
    val LabelCompact = 11.5.sp
    val BodyCompact = 12.sp
    val MonoCompact = 12.5.sp
    val Mono = 13.sp
    val Input = 13.5.sp
    val Body = 14.sp
    val BodyLarge = 15.sp
    val TitleMedium = 16.sp
    val TitleLarge = 18.sp
    val HeadlineSmall = 22.sp
    val SpeedDialBadge = 24.sp
    val HeadlineLarge = 28.sp
}

object OrbitLineHeights {
    val Compact = 13.sp
    val Caption = 14.sp
    val LabelSmall = 15.sp
    val BodySmall = 16.sp
    val Mono = 18.sp
    val Body = 20.sp
    val Title = 22.sp
    val TitleLarge = 24.sp
    val HeadlineSmall = 28.sp
    val HeadlineLarge = 34.sp
}

object OrbitLetterSpacings {
    val TightDisplay = (-0.5).sp
    val Title = (-0.2).sp
    val Kicker = 0.8.sp
}

val OrbitTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Bold,
        fontSize = OrbitFontSizes.HeadlineLarge,
        lineHeight = OrbitLineHeights.HeadlineLarge,
        letterSpacing = OrbitLetterSpacings.TightDisplay
    ),
    headlineSmall = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = OrbitFontSizes.HeadlineSmall,
        lineHeight = OrbitLineHeights.HeadlineSmall
    ),
    titleLarge = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = OrbitFontSizes.TitleLarge,
        lineHeight = OrbitLineHeights.TitleLarge
    ),
    titleMedium = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Medium,
        fontSize = OrbitFontSizes.TitleMedium,
        lineHeight = OrbitLineHeights.Title
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = OrbitFontSizes.BodyLarge,
        lineHeight = OrbitLineHeights.Title
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = OrbitFontSizes.Body,
        lineHeight = OrbitLineHeights.Body
    ),
    bodySmall = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = OrbitFontSizes.BodyCompact,
        lineHeight = OrbitLineHeights.BodySmall
    ),
    labelLarge = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = OrbitFontSizes.Body,
        lineHeight = OrbitLineHeights.Body
    ),
    labelMedium = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Medium,
        fontSize = OrbitFontSizes.BodyCompact,
        lineHeight = OrbitLineHeights.BodySmall
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = OrbitFontSizes.Caption,
        lineHeight = OrbitLineHeights.LabelSmall
    )
)

val OrbitMonoStyle = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontWeight = FontWeight.Normal,
    fontSize = OrbitFontSizes.Mono,
    lineHeight = OrbitLineHeights.Mono
)

object OrbitTextStyles {
    val Mono: TextStyle
        get() = OrbitMonoStyle

    val MonoCompact: TextStyle = OrbitMonoStyle.copy(
        fontSize = OrbitFontSizes.MonoCompact
    )

    val MonoCaption: TextStyle = OrbitMonoStyle.copy(
        fontSize = OrbitFontSizes.Caption
    )

    val SpeedDialBadge: TextStyle = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Bold,
        fontSize = OrbitFontSizes.SpeedDialBadge
    )

    val SheetTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = OrbitLetterSpacings.Title
        )

    val SheetKicker: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = OrbitFontSizes.CaptionCompact,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = OrbitLetterSpacings.Kicker
        )

    val BentoLabel: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = OrbitFontSizes.Caption,
            lineHeight = OrbitLineHeights.Compact
        )

    val PillLabel: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = OrbitFontSizes.LabelCompact
        )

    val Badge: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = OrbitFontSizes.CaptionCompact,
            fontWeight = FontWeight.Medium
        )

    val BadgeBold: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = OrbitFontSizes.CaptionCompact,
            fontWeight = FontWeight.SemiBold
        )

    val MicroBadge: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = OrbitFontSizes.Micro,
            fontWeight = FontWeight.Bold
        )

    val Input: TextStyle
        @Composable get() = MaterialTheme.typography.bodySmall.copy(
            fontSize = OrbitFontSizes.Input
        )

    val CountBadge: TextStyle
        @Composable get() = MaterialTheme.typography.labelMedium.copy(
            fontSize = OrbitFontSizes.BodyCompact,
            fontWeight = FontWeight.Bold
        )
}

