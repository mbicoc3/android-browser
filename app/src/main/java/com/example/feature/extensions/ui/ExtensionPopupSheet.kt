package com.example.feature.extensions.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSheetHeader
import com.example.feature.extensions.model.ExtensionPopupState
import org.mozilla.geckoview.GeckoView

@Composable
fun ExtensionPopupSheet(
    popupState: ExtensionPopupState,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    val surfaceColorArgb = MaterialTheme.colorScheme.surface.toArgb()

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = false,
        modifier = Modifier.testTag("extension_popup_sheet")
    ) {
        OrbitSheetHeader(
            title = popupState.title,
            icon = Icons.Rounded.Extension,
            trailing = {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("extension_popup_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .clip(RoundedCornerShape(14.dp))
        ) {
            val resolvedHeight = if (constraints.hasBoundedHeight && maxHeight.value.isFinite()) {
                (maxHeight * 0.62f).coerceIn(300.dp, 500.dp)
            } else {
                440.dp
            }
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(resolvedHeight)
                    .testTag("extension_popup_geckoview"),
                factory = { context ->
                    GeckoView(context).apply {
                        coverUntilFirstPaint(surfaceColorArgb)
                        popupState.session.setActive(true)
                        runCatching { popupState.session.setFocused(true) }
                        setSession(popupState.session)
                    }
                },
                update = { geckoView ->
                    if (geckoView.session !== popupState.session) {
                        geckoView.releaseSession()
                        popupState.session.setActive(true)
                        runCatching { popupState.session.setFocused(true) }
                        geckoView.setSession(popupState.session)
                    }
                },
                onRelease = { geckoView ->
                    runCatching { geckoView.releaseSession() }
                }
            )
        }
    }
}
