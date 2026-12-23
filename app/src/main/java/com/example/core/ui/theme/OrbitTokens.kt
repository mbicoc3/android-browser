package com.example.core.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Centralized UI dimension, shape, border, elevation, alpha, and motion property variables
 * shared across `core/ui/components` and all `feature` screens.
 */
object OrbitRadii {
    val Micro = 3.dp
    val Tiny = 4.dp
    val Compact = 6.dp
    val Badge = 7.dp
    val Chip = 8.dp
    val TabIndicator = 9.dp
    val Row = 10.dp
    val Control = 12.dp
    val Tile = 14.dp
    val Card = 16.dp
    val Panel = 16.dp
    val Popup = 16.dp
    val Fab = 16.dp
    val Segment = 16.dp
    val GroupCard = 20.dp
    val Dialog = 22.dp
    val Sheet = 24.dp
    val ExtraLarge = 28.dp
    val Pill = 999.dp
}

object OrbitShapeTokens {
    val Micro = RoundedCornerShape(OrbitRadii.Micro)
    val Tiny = RoundedCornerShape(OrbitRadii.Tiny)
    val Compact = RoundedCornerShape(OrbitRadii.Compact)
    val Badge = RoundedCornerShape(OrbitRadii.Badge)
    val Chip = RoundedCornerShape(OrbitRadii.Chip)
    val TabIndicator = RoundedCornerShape(OrbitRadii.TabIndicator)
    val Row = RoundedCornerShape(OrbitRadii.Row)
    val Control = RoundedCornerShape(OrbitRadii.Control)
    val Tile = RoundedCornerShape(OrbitRadii.Tile)
    val Card = RoundedCornerShape(OrbitRadii.Card)
    val Panel = RoundedCornerShape(OrbitRadii.Panel)
    val Popup = RoundedCornerShape(OrbitRadii.Popup)
    val Fab = RoundedCornerShape(OrbitRadii.Fab)
    val GroupCard = RoundedCornerShape(OrbitRadii.GroupCard)
    val Dialog = RoundedCornerShape(OrbitRadii.Dialog)
    val SheetTop = RoundedCornerShape(topStart = OrbitRadii.Sheet, topEnd = OrbitRadii.Sheet)
    val Omnibox = RoundedCornerShape(OrbitSizes.OmniboxHeight / 2)
    val Pill = RoundedCornerShape(OrbitRadii.Pill)
}

object OrbitSizes {
    val ControlHeight = 40.dp
    val InputMinHeight = 42.dp
    val CompactTileHeight = 48.dp
    val MenuRowMinHeight = 44.dp
    val RowMinHeight = 46.dp
    val CapsuleHeight = 32.dp
    val OmniboxHeight = 40.dp
    val StartSearchHeight = 52.dp
    val TopBarHeight = 52.dp
    val SettingsIconBox = 34.dp
    val BentoIconWell = 42.dp
    val BentoTileMinHeight = 76.dp
    val BentoRowHeight = 78.dp
    val SpeedDialTileHeight = 94.dp
    val SpeedDialTileBox = 56.dp

    val GroupHeaderHeight = 38.dp
    val GroupBadgeSize = 21.dp
    val GroupSheetBadgeSize = 28.dp

    val DotIndicator = 5.dp
    val PagerDotHeight = 6.dp
    val PagerDotActiveWidth = 18.dp
    val DragHandleWidth = 36.dp
    val DragHandleHeight = 4.dp

    val ProgressMini = 14.dp
    val IconTiny = 12.dp
    val IconSmall = 14.dp
    val IconCompact = 15.dp
    val IconAction = 16.dp
    val IconSearch = 17.dp
    val IconMedium = 18.dp
    val IconMenu = 19.dp
    val IconStandard = 20.dp
    val IconTile = 22.dp
    val IconLarge = 26.dp

    val IconBoxSmall = 22.dp
    val IconBoxMedium = 24.dp
    val IconBoxHeader = 26.dp
    val CompactIconButton = 28.dp
    val DialogCloseButton = 34.dp

    val DialogMaxWidth = 420.dp
    val DialogMaxBodyHeight = 440.dp
    val PopupMinWidth = 224.dp
    val PopupMaxWidth = 272.dp
    val BadgeMaxWidth = 160.dp

    val DividerInsetStart = 54.dp
    val DividerInsetEdge = 14.dp

    val TabCardPreviewHeight = 228.dp
    val TabCardCompactHeight = 132.dp
    val TabRowThumb = 46.dp
    val TabBadgeBox = 23.dp
    val ContextTargetThumb = 50.dp
    val ChoiceListMaxHeight = 380.dp

    val EmptyStateCompactThreshold = 400.dp
    val EmptyStateUltraCompactThreshold = 210.dp
    val EmptyStateImageCompactWidth = 168.dp
    val EmptyStateImageWidth = 260.dp
    val EmptyStateImageCompactHeight = 104.dp
    val EmptyStateImageHeight = 176.dp
    val EmptyStateSubtitleMaxWidth = 320.dp

    const val SwitchScale = 0.80f
}

object OrbitBorders {
    val Subtle = 0.5.dp
    val Divider = 0.6.dp
    val Hairline = 0.8.dp
    val Standard = 1.dp
    val ActivePill = 1.1.dp
    val Focused = 1.2.dp
    val SelectedCard = 1.4.dp
    val ProgressStroke = 1.8.dp
    val HighlightedCard = 2.dp
}

object OrbitElevations {
    val None = 0.dp
    val Subtle = 1.dp
    val HighlightedCard = 2.dp
    val FabDefault = 3.dp
    val TileRaised = 4.dp
    val FabPressed = 6.dp
    val Popup = 14.dp
    val Dialog = 18.dp
}

object OrbitAlphas {
    const val DisabledIcon = 0.36f
    const val DisabledMenuIcon = 0.38f
    const val DisabledBorder = 0.40f
    const val SubtleBorder = 0.42f
    const val DisabledText = 0.42f
    const val DisabledContent = 0.45f
    const val DisabledButtonText = 0.48f
    const val DisabledContainer = 0.50f
    const val DisabledTextSoft = 0.55f
    const val DisabledInput = 0.60f
    const val MutedOutline = 0.65f
    const val Placeholder = 0.68f
    const val ActiveBorderSoft = 0.72f
    const val ActiveBorder = 0.78f
    const val Kicker = 0.82f
    const val OverlayBadge = 0.88f

    const val GhostDestructiveLight = 0.05f
    const val DestructiveLight = 0.06f
    const val GhostDestructiveDark = 0.10f
    const val StatusPillLight = 0.10f
    const val BadgeLight = 0.11f
    const val DestructiveDark = 0.12f
    const val TintDark = 0.16f
    const val SubtleWhiteBorder = 0.20f
    const val StatusBorder = 0.32f
    const val InactiveDot = 0.34f
    const val BadgeBorder = 0.35f
    const val ScrimShadow = 0.55f
}

object OrbitMotion {
    const val ProgressFadeInMs = 110
    const val FastMs = 160
    const val StandardMs = 180
    const val ProgressFadeOutMs = 200
    const val ProgressFadeOutDelayMs = 60
    const val EmphasizedMs = 220
    const val ProgressCreepMs = 1800
}
