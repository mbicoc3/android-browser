package com.example.feature.extensions.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.OrbitGeckoView
import com.example.feature.browser.ui.BrowserJsDialogHost
import com.example.feature.browser.ui.BrowserWebPromptHost
import com.example.feature.browser.ui.rememberBrowserWebChromeState
import com.example.feature.extensions.model.ExtensionPopupState

@SuppressLint("ClickableViewAccessibility")
@Composable
fun ExtensionPopupSheet(
    popupState: ExtensionPopupState,
    onDismiss: () -> Unit,
    onReload: () -> Unit = {
        if (popupState.session.isOpen) {
            runCatching { popupState.session.reload() }
        }
    },
    onOpenOptions: (() -> Unit)? = null,
    onRegisterChromeHandlers: (EngineChromeUiHandlers?) -> Unit = {}
) {
    val surfaceColorArgb = MaterialTheme.colorScheme.surface.toArgb()
    val webChromeState = rememberBrowserWebChromeState(
        activeTabId = popupState.extensionId,
        onCloseTabRequested = onDismiss
    )

    DisposableEffect(popupState.extensionId, webChromeState.handlers) {
        onRegisterChromeHandlers(webChromeState.handlers)
        onDispose {
            onRegisterChromeHandlers(null)
        }
    }

    ExtensionPopupSheetContent(
        title = popupState.title,
        iconBitmap = popupState.iconBitmap,
        hasOptionsPage = !popupState.optionsPageUrl.isNullOrBlank() && onOpenOptions != null,
        isLoading = popupState.isLoading,
        progress = popupState.progress,
        onDismiss = onDismiss,
        onReload = onReload,
        onOpenOptions = onOpenOptions
    ) { resolvedHeight ->
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .height(resolvedHeight)
                .testTag("extension_popup_geckoview"),
            factory = { context ->
                OrbitGeckoView(context).apply {
                    coverUntilFirstPaint(surfaceColorArgb)
                    suppressConsumedTopBottomInsets = true
                    suppressConsumedImeInset = true
                    syncAutofillPolicy(enabled = false, isIncognito = false, allowInPrivate = false, url = null)
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN,
                            MotionEvent.ACTION_MOVE -> {
                                view.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        false
                    }
                    if (popupState.session.isOpen) {
                        popupState.session.setActive(true)
                        runCatching { popupState.session.setFocused(true) }
                        setSession(popupState.session)
                    }
                }
            },
            update = { geckoView ->
                if (geckoView.session !== popupState.session) {
                    if (geckoView.session != null) {
                        runCatching { geckoView.releaseSession() }
                    }
                    if (popupState.session.isOpen) {
                        popupState.session.setActive(true)
                        runCatching { popupState.session.setFocused(true) }
                        geckoView.setSession(popupState.session)
                    }
                }
                geckoView.syncAutofillPolicy(enabled = false, isIncognito = false, allowInPrivate = false, url = null)
            },
            onRelease = { geckoView ->
                runCatching { geckoView.releaseSession() }
            }
        )
    }

    BrowserJsDialogHost(
        request = webChromeState.activeJsDialog,
        onDismissed = webChromeState.dismissJsDialog
    )

    BrowserWebPromptHost(
        request = webChromeState.activeWebPrompt,
        onDismissed = webChromeState.dismissWebPrompt
    )

    com.example.feature.browser.ui.BrowserSitePermissionHost(
        siteRequest = webChromeState.activeSitePermissionPrompt,
        androidRequest = webChromeState.activeAndroidPermissionPrompt,
        onDismissSiteRequest = webChromeState.dismissSitePermissionPrompt,
        onDismissAndroidRequest = webChromeState.dismissAndroidPermissionPrompt
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExtensionPopupSheetContent(
    title: String,
    iconBitmap: android.graphics.Bitmap? = null,
    hasOptionsPage: Boolean = false,
    isLoading: Boolean = false,
    progress: Int = 100,
    onDismiss: () -> Unit,
    onReload: () -> Unit = {},
    onOpenOptions: (() -> Unit)? = null,
    viewport: @Composable (Dp) -> Unit = { height ->
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
        )
    }
) {
    BackHandler(onBack = onDismiss)
    val resolvedBitmap = remember(iconBitmap) { iconBitmap?.asImageBitmap() }

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = false,
        applyImePadding = false,
        modifier = Modifier.testTag("extension_popup_sheet")
    ) {
        OrbitSheetHeader(
            title = title,
            icon = Icons.Outlined.Extension,
            leading = if (resolvedBitmap != null) {
                {
                    Image(
                        bitmap = resolvedBitmap,
                        contentDescription = null,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(OrbitShapeTokens.Tiny)
                    )
                }
            } else {
                null
            },
            trailing = {
                if (hasOptionsPage && onOpenOptions != null) {
                    IconButton(
                        onClick = onOpenOptions,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("extension_popup_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.extensions_open_options),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onReload,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("extension_popup_reload_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.extensions_popup_reload),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("extension_popup_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        if (isLoading) {
            LinearProgressIndicator(
                progress = { (progress / 100f).coerceIn(0.08f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .testTag("extension_popup_progress")
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.imeAnimationTarget)
                .clip(OrbitShapeTokens.Tile)
        ) {
            val resolvedHeight = if (constraints.hasBoundedHeight && maxHeight.value.isFinite()) {
                (maxHeight * 0.72f).coerceIn(340.dp, 580.dp)
            } else {
                480.dp
            }
            viewport(resolvedHeight)
        }
    }
}
