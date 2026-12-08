package com.example.feature.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitTextField
import com.example.feature.browser.webview.WebChromeUiHandlers
import com.example.feature.browser.webview.WebJsDialogRequest

@Stable
internal class BrowserWebChromeState(
    val handlers: WebChromeUiHandlers,
    customVideoViewProvider: () -> View?,
    activeJsDialogProvider: () -> WebJsDialogRequest?,
    val exitFullscreen: () -> Unit,
    val dismissJsDialog: () -> Unit
) {
    private val _customVideoViewProvider = customVideoViewProvider
    private val _activeJsDialogProvider = activeJsDialogProvider

    val customVideoView: View?
        get() = _customVideoViewProvider()

    val activeJsDialog: WebJsDialogRequest?
        get() = _activeJsDialogProvider()
}

@Composable
internal fun rememberBrowserWebChromeState(
    activeTabId: String?,
    onOpenPopupUrl: ((String) -> Unit)? = null
): BrowserWebChromeState {
    var customVideoView by remember { mutableStateOf<View?>(null) }
    var customVideoCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var activeJsDialog by remember { mutableStateOf<WebJsDialogRequest?>(null) }
    val fileChooserHandler = rememberWebFileChooserLauncher()
    val latestPopupHandler = rememberUpdatedState(onOpenPopupUrl)

    val exitFullscreen: () -> Unit = remember {
        {
            customVideoCallback?.onCustomViewHidden()
            customVideoCallback = null
            customVideoView = null
        }
    }

    val handlers = remember(fileChooserHandler) {
        WebChromeUiHandlers(
            onShowFileChooser = fileChooserHandler,
            onShowCustomView = { view, callback ->
                customVideoCallback?.onCustomViewHidden()
                customVideoView = view
                customVideoCallback = callback
            },
            onHideCustomView = {
                customVideoCallback = null
                customVideoView = null
            },
            onJsDialog = { request ->
                activeJsDialog = request
            },
            onOpenPopupUrl = { url ->
                latestPopupHandler.value?.invoke(url)
            }
        )
    }

    DisposableEffect(activeTabId) {
        onDispose {
            customVideoCallback?.onCustomViewHidden()
            customVideoCallback = null
            customVideoView = null
            activeJsDialog = null
        }
    }

    return remember(handlers) {
        BrowserWebChromeState(
            handlers = handlers,
            customVideoViewProvider = { customVideoView },
            activeJsDialogProvider = { activeJsDialog },
            exitFullscreen = exitFullscreen,
            dismissJsDialog = { activeJsDialog = null }
        )
    }
}

@Composable
internal fun rememberWebFileChooserLauncher(): (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean {
    var pendingCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var pendingParams by remember { mutableStateOf<WebChromeClient.FileChooserParams?>(null) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val callback = pendingCallback
        val params = pendingParams
        pendingCallback = null
        pendingParams = null
        if (callback == null) return@rememberLauncherForActivityResult

        val parsed = WebChromeClient.FileChooserParams.parseResult(
            activityResult.resultCode,
            activityResult.data
        )
        val uris = when {
            !parsed.isNullOrEmpty() -> parsed
            activityResult.resultCode == Activity.RESULT_OK && activityResult.data != null -> {
                val data = activityResult.data!!
                val clip = data.clipData
                if (clip != null && clip.itemCount > 0) {
                    (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.toTypedArray()
                } else {
                    data.data?.let { arrayOf(it) }
                }
            }
            else -> null
        }
        callback.onReceiveValue(uris?.takeIf { it.isNotEmpty() })
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingCallback?.onReceiveValue(null)
            pendingCallback = null
            pendingParams = null
        }
    }

    return remember {
        { filePathCallback, fileChooserParams ->
            pendingCallback?.onReceiveValue(null)
            pendingCallback = filePathCallback
            pendingParams = fileChooserParams

            val allowMultiple =
                fileChooserParams?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
            val primaryIntent = runCatching { fileChooserParams?.createIntent() }.getOrNull()
                ?.apply {
                    if (allowMultiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            val fallbackIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                if (allowMultiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }

            val launched = runCatching {
                launcher.launch(primaryIntent ?: fallbackIntent)
            }.isSuccess || (primaryIntent != null && runCatching {
                launcher.launch(fallbackIntent)
            }.isSuccess)

            if (!launched) {
                pendingCallback = null
                pendingParams = null
                filePathCallback.onReceiveValue(null)
            }
            launched
        }
    }
}

@Composable
internal fun BrowserFullscreenVideoOverlay(
    customView: View,
    onExitFullscreen: () -> Unit
) {
    val hostView = LocalView.current

    BackHandler(enabled = true) {
        onExitFullscreen()
    }

    DisposableEffect(customView, hostView) {
        val window = hostView.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, hostView) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    (customView.parent as? ViewGroup)?.removeView(customView)
                    addView(
                        customView,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            },
            update = { container ->
                if (customView.parent !== container) {
                    (customView.parent as? ViewGroup)?.removeView(customView)
                    container.removeAllViews()
                    container.addView(
                        customView,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            }
        )
    }
}

@Composable
internal fun BrowserJsDialogHost(
    request: WebJsDialogRequest?,
    onDismissed: () -> Unit
) {
    if (request == null) return

    var responded by remember(request) { mutableStateOf(false) }
    var promptText by remember(request) {
        mutableStateOf((request as? WebJsDialogRequest.Prompt)?.defaultValue.orEmpty())
    }

    val confirmDialog: () -> Unit = {
        if (!responded) {
            responded = true
            when (request) {
                is WebJsDialogRequest.Alert -> request.result.confirm()
                is WebJsDialogRequest.Confirm -> request.result.confirm()
                is WebJsDialogRequest.Prompt -> request.result.confirm(promptText)
            }
            onDismissed()
        }
    }

    val cancelDialog: () -> Unit = {
        if (!responded) {
            responded = true
            when (request) {
                is WebJsDialogRequest.Alert -> request.result.cancel()
                is WebJsDialogRequest.Confirm -> request.result.cancel()
                is WebJsDialogRequest.Prompt -> request.result.cancel()
            }
            onDismissed()
        }
    }

    DisposableEffect(request) {
        onDispose {
            if (!responded) {
                responded = true
                when (request) {
                    is WebJsDialogRequest.Alert -> request.result.cancel()
                    is WebJsDialogRequest.Confirm -> request.result.cancel()
                    is WebJsDialogRequest.Prompt -> request.result.cancel()
                }
            }
        }
    }

    val hostLabel = UrlUtils.extractHost(request.url).ifBlank { request.url }
    val title = when (request) {
        is WebJsDialogRequest.Alert -> stringResource(R.string.js_dialog_alert_title)
        is WebJsDialogRequest.Confirm -> stringResource(R.string.js_dialog_confirm_title)
        is WebJsDialogRequest.Prompt -> stringResource(R.string.js_dialog_prompt_title)
    }
    val icon = when (request) {
        is WebJsDialogRequest.Alert -> Icons.Rounded.Info
        is WebJsDialogRequest.Confirm -> Icons.AutoMirrored.Rounded.HelpOutline
        is WebJsDialogRequest.Prompt -> Icons.Rounded.Edit
    }

    OrbitDialog(
        onDismissRequest = cancelDialog,
        title = title,
        subtitle = hostLabel,
        icon = icon,
        actions = {
            if (request !is WebJsDialogRequest.Alert) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = cancelDialog,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("js_dialog_cancel")
                )
            }
            OrbitPrimaryButton(
                text = stringResource(R.string.js_dialog_ok),
                onClick = confirmDialog,
                modifier = Modifier
                    .weight(1f)
                    .testTag("js_dialog_confirm")
            )
        }
    ) {
        if (request.message.isNotBlank()) {
            Text(
                text = request.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (request is WebJsDialogRequest.Prompt) {
            OrbitTextField(
                value = promptText,
                onValueChange = { promptText = it },
                placeholder = stringResource(R.string.js_dialog_prompt_placeholder),
                singleLine = false,
                maxLines = 4,
                modifier = Modifier.testTag("js_dialog_prompt_input")
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
