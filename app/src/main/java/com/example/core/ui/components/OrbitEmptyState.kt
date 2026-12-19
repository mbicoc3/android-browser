package com.example.core.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import com.example.R
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitEmptyState(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth()
    ) {
        val hasBoundedHeight = constraints.hasBoundedHeight
        val compactVertical = hasBoundedHeight && maxHeight < OrbitSizes.EmptyStateCompactThreshold
        val ultraCompactVertical = hasBoundedHeight && maxHeight < OrbitSizes.EmptyStateUltraCompactThreshold
        val columnModifier = if (hasBoundedHeight) {
            Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }
        Column(
            modifier = columnModifier.padding(
                horizontal = OrbitSpacing.lg,
                vertical = if (compactVertical) OrbitSpacing.sm else OrbitSpacing.lg
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (!ultraCompactVertical) {
                Image(
                    painter = painterResource(id = R.drawable.img_empty_state_1795536369734),
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .widthIn(
                            max = if (compactVertical) {
                                OrbitSizes.EmptyStateImageCompactWidth
                            } else {
                                OrbitSizes.EmptyStateImageWidth
                            }
                        )
                        .height(
                            if (compactVertical) {
                                OrbitSizes.EmptyStateImageCompactHeight
                            } else {
                                OrbitSizes.EmptyStateImageHeight
                            }
                        )
                        .clip(OrbitTheme.shapes.large)
                )
                Spacer(modifier = Modifier.height(if (compactVertical) OrbitSpacing.sm else OrbitSpacing.lg))
            }
            Text(
                text = title,
                style = OrbitTheme.typography.titleLarge,
                color = OrbitTheme.colors.onBackground,
                textAlign = TextAlign.Center
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(OrbitSpacing.sm))
                Text(
                    text = subtitle,
                    style = OrbitTheme.typography.bodyMedium,
                    color = OrbitTheme.colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = OrbitSizes.EmptyStateSubtitleMaxWidth)
                )
            }
            if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                Spacer(modifier = Modifier.height(if (compactVertical) OrbitSpacing.sm else OrbitSpacing.md))
                OrbitPrimaryButton(
                    text = actionLabel,
                    onClick = onActionClick,
                    modifier = Modifier.testTag("empty_state_action_button")
                )
            }
        }
    }
}
