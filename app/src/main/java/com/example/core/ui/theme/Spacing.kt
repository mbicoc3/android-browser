package com.example.core.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object OrbitSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val compact = 6.dp
    val sm = 8.dp
    val ten = 10.dp
    val medium = 12.dp
    val edge = 14.dp
    val md = 16.dp
    val section = 20.dp
    val lg = 24.dp
    val xl = 32.dp
    val touchTargetMin = 48.dp
}

val OrbitShapes = Shapes(
    extraSmall = RoundedCornerShape(OrbitRadii.Chip),
    small = RoundedCornerShape(OrbitRadii.Control),
    medium = RoundedCornerShape(OrbitRadii.Card),
    large = RoundedCornerShape(OrbitRadii.Dialog),
    extraLarge = RoundedCornerShape(OrbitRadii.ExtraLarge)
)
