package com.example.feature.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitTextField
import com.example.core.webengine.AndroidPermissionPromptRequest
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineFileChooserRequest
import com.example.core.webengine.EngineJsDialogRequest
import com.example.core.webengine.EngineWebPromptRequest
import com.example.core.webengine.SitePermissionPromptRequest
import org.mozilla.geckoview.GeckoSession

@Stable
internal class BrowserWebChromeState(
    val handlers: EngineChromeUiHandlers,
    fullscreenProvider: () -> Boolean,
    activeJsDialogProvider: () -> EngineJsDialogRequest?,
    activeWebPromptProvider: () -> EngineWebPromptRequest?,
    activeSitePermissionProvider: () -> SitePermissionPromptRequest?,
    activeAndroidPermissionProvider: () -> AndroidPermissionPromptRequest?,
    val clearFullscreenFlag: () -> Unit,
    val dismissJsDialog: () -> Unit,
    val dismissWebPrompt: () -> Unit,
    val dismissSitePermissionPrompt: () -> Unit,
    val dismissAndroidPermissionPrompt: () -> Unit
) {
    private val _fullscreenProvider = fullscreenProvider
    private val _activeJsDialogProvider = activeJsDialogProvider
    private val _activeWebPromptProvider = activeWebPromptProvider
    private val _activeSitePermissionProvider = activeSitePermissionProvider
    private val _activeAndroidPermissionProvider = activeAndroidPermissionProvider

    val isFullscreenVideo: Boolean
        get() = _fullscreenProvider()

    val activeJsDialog: EngineJsDialogRequest?
        get() = _activeJsDialogProvider()

    val activeWebPrompt: EngineWebPromptRequest?
        get() = _activeWebPromptProvider()

    val activeSitePermissionPrompt: SitePermissionPromptRequest?
        get() = _activeSitePermissionProvider()

    val activeAndroidPermissionPrompt: AndroidPermissionPromptRequest?
        get() = _activeAndroidPermissionProvider()
}

@Composable
internal fun rememberBrowserWebChromeState(
    activeTabId: String?,
    onOpenPopupUrl: ((String) -> Unit)? = null,
    onOpenPopupSession: ((String) -> GeckoSession?)? = null,
    onCloseTabRequested: (() -> Unit)? = null,
    onCloseSpecificTabRequested: ((String) -> Unit)? = null,
    onInstallExtensionFromUrl: ((String) -> Unit)? = null
): BrowserWebChromeState {
    var isFullscreenVideo by remember { mutableStateOf(false) }
    val jsDialogQueue = remember { mutableStateListOf<EngineJsDialogRequest>() }
    val webPromptQueue = remember { mutableStateListOf<EngineWebPromptRequest>() }
    var activeSitePermission by remember { mutableStateOf<SitePermissionPromptRequest?>(null) }
    var activeAndroidPermission by remember { mutableStateOf<AndroidPermissionPromptRequest?>(null) }
    val fileChooserHandler = rememberEngineFileChooserLauncher()
    val latestPopupHandler = rememberUpdatedState(onOpenPopupUrl)
    val latestPopupSessionHandler = rememberUpdatedState(onOpenPopupSession)
    val latestCloseTabHandler = rememberUpdatedState(onCloseTabRequested)
    val latestCloseSpecificTabHandler = rememberUpdatedState(onCloseSpecificTabRequested)
    val latestExtensionInstallHandler = rememberUpdatedState(onInstallExtensionFromUrl)

    val handlers = remember(fileChooserHandler) {
        EngineChromeUiHandlers(
            onShowFileChooser = fileChooserHandler,
            onFullscreenChanged = { fullscreen ->
                isFullscreenVideo = fullscreen
            },
            onJsDialog = { request ->
                jsDialogQueue.add(request)
            },
            onWebPrompt = { prompt ->
                webPromptQueue.add(prompt)
            },
            onSitePermissionPrompt = { req ->
                activeSitePermission = req
            },
            onAndroidPermissionsPrompt = { req ->
                activeAndroidPermission = req
            },
            onOpenPopupUrl = { url ->
                latestPopupHandler.value?.invoke(url)
            },
            onOpenPopupSession = { uri ->
                latestPopupSessionHandler.value?.invoke(uri)
            },
            onCloseTabRequested = {
                latestCloseTabHandler.value?.invoke()
            },
            onCloseSpecificTabRequested = { tabId ->
                latestCloseSpecificTabHandler.value?.invoke(tabId)
                    ?: latestCloseTabHandler.value?.invoke()
            },
            onInstallExtensionFromUrl = { url ->
                latestExtensionInstallHandler.value?.invoke(url)
            }
        )
    }

    LaunchedEffect(activeTabId) {
        isFullscreenVideo = false
        val discardedJs = jsDialogQueue.filter { it.tabId != activeTabId }
        if (discardedJs.isNotEmpty()) {
            jsDialogQueue.removeAll(discardedJs.toSet())
            discardedJs.forEach(::cancelJsDialogRequest)
        }
        val discardedWeb = webPromptQueue.filter { it.tabId != activeTabId }
        if (discardedWeb.isNotEmpty()) {
            webPromptQueue.removeAll(discardedWeb.toSet())
            discardedWeb.forEach(::cancelWebPromptRequest)
        }
        if (activeSitePermission != null && activeSitePermission?.tabId != activeTabId) {
            activeSitePermission = null
        }
        if (activeAndroidPermission != null && activeAndroidPermission?.tabId != activeTabId) {
            activeAndroidPermission = null
        }
    }

    return remember(handlers) {
        BrowserWebChromeState(
            handlers = handlers,
            fullscreenProvider = { isFullscreenVideo },
            activeJsDialogProvider = { jsDialogQueue.firstOrNull() },
            activeWebPromptProvider = { webPromptQueue.firstOrNull() },
            activeSitePermissionProvider = { activeSitePermission },
            activeAndroidPermissionProvider = { activeAndroidPermission },
            clearFullscreenFlag = { isFullscreenVideo = false },
            dismissJsDialog = { if (jsDialogQueue.isNotEmpty()) jsDialogQueue.removeAt(0) },
            dismissWebPrompt = { if (webPromptQueue.isNotEmpty()) webPromptQueue.removeAt(0) },
            dismissSitePermissionPrompt = { activeSitePermission = null },
            dismissAndroidPermissionPrompt = { activeAndroidPermission = null }
        )
    }
}

internal fun cancelJsDialogRequest(request: EngineJsDialogRequest) {
    when (request) {
        is EngineJsDialogRequest.Alert -> request.onCancel()
        is EngineJsDialogRequest.Confirm -> request.onCancel()
        is EngineJsDialogRequest.Prompt -> request.onCancel()
    }
}

internal fun cancelWebPromptRequest(request: EngineWebPromptRequest) {
    when (request) {
        is EngineWebPromptRequest.Choice -> request.onCancel()
        is EngineWebPromptRequest.DateTime -> request.onCancel()
        is EngineWebPromptRequest.Color -> request.onCancel()
        is EngineWebPromptRequest.Auth -> request.onCancel()
        is EngineWebPromptRequest.ConfirmAction -> request.onCancel()
    }
}

@Composable
internal fun rememberEngineFileChooserLauncher(): (EngineFileChooserRequest) -> Boolean {
    var pendingCallback by remember { mutableStateOf<((Array<Uri>?) -> Unit)?>(null) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val callback = pendingCallback
        pendingCallback = null
        if (callback == null) return@rememberLauncherForActivityResult

        val uris = if (activityResult.resultCode == Activity.RESULT_OK && activityResult.data != null) {
            val data = activityResult.data!!
            val clip = data.clipData
            if (clip != null && clip.itemCount > 0) {
                (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.toTypedArray()
            } else {
                data.data?.let { arrayOf(it) }
            }
        } else {
            null
        }
        callback(uris?.takeIf { it.isNotEmpty() })
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingCallback?.invoke(null)
            pendingCallback = null
        }
    }

    return remember {
        { request ->
            pendingCallback?.invoke(null)
            pendingCallback = request.onResult

            val mimeFilter = normalizeAcceptTypesToMimeFilters(request.acceptTypes)
            val allImages = mimeFilter.isNotEmpty() && mimeFilter.all { it.startsWith("image/") }
            val primaryIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                type = when {
                    mimeFilter.size == 1 -> mimeFilter.first()
                    allImages -> "image/*"
                    else -> "*/*"
                }
                if (mimeFilter.size > 1 && !allImages) {
                    putExtra(Intent.EXTRA_MIME_TYPES, mimeFilter.toTypedArray())
                }
                if (request.allowMultiple) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
            val fallbackIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                type = if (allImages) "image/*" else "*/*"
                if (request.allowMultiple) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }

            val launched = runCatching {
                launcher.launch(primaryIntent)
            }.isSuccess || runCatching {
                launcher.launch(fallbackIntent)
            }.isSuccess

            if (!launched) {
                pendingCallback = null
                request.onResult(null)
            }
            launched
        }
    }
}

internal fun normalizeAcceptTypesToMimeFilters(acceptTypes: List<String>): List<String> {
    if (acceptTypes.isEmpty()) return emptyList()
    val mimeMap = MimeTypeMap.getSingleton()
    return acceptTypes
        .flatMap { it.split(',') }
        .map { it.trim().lowercase() }
        .mapNotNull { token ->
            when {
                token.isBlank() || token == "*/*" -> null
                token.contains('/') -> token
                token.startsWith('.') && token.length > 1 -> {
                    val ext = token.removePrefix(".")
                    mimeMap.getMimeTypeFromExtension(ext) ?: when (ext) {
                        "jpg", "jpeg" -> "image/jpeg"
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        "svg" -> "image/svg+xml"
                        "heic" -> "image/heic"
                        "avif" -> "image/avif"
                        "pdf" -> "application/pdf"
                        "doc" -> "application/msword"
                        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                        "xls" -> "application/vnd.ms-excel"
                        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        "ppt" -> "application/vnd.ms-powerpoint"
                        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                        "csv" -> "text/csv"
                        "txt" -> "text/plain"
                        "json" -> "application/json"
                        "xml" -> "application/xml"
                        "zip" -> "application/zip"
                        "mp3" -> "audio/mpeg"
                        "m4a" -> "audio/mp4"
                        "ogg" -> "audio/ogg"
                        "wav" -> "audio/wav"
                        "mp4" -> "video/mp4"
                        "webm" -> "video/webm"
                        "mov" -> "video/quicktime"
                        else -> null
                    }
                }
                else -> null
            }
        }
        .distinct()
}

@Composable
internal fun BrowserFullscreenSystemBarsEffect(
    isFullscreen: Boolean,
    onExitFullscreen: () -> Unit
) {
    if (!isFullscreen) return

    val hostView = LocalView.current

    BackHandler(enabled = true) {
        onExitFullscreen()
    }

    DisposableEffect(isFullscreen, hostView) {
        val window = hostView.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, hostView) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
internal fun BrowserJsDialogHost(
    request: EngineJsDialogRequest?,
    onDismissed: () -> Unit
) {
    if (request == null) return

    var responded by remember(request) { mutableStateOf(false) }
    var promptText by remember(request) {
        mutableStateOf((request as? EngineJsDialogRequest.Prompt)?.defaultValue.orEmpty())
    }

    val confirmDialog: () -> Unit = {
        if (!responded) {
            responded = true
            when (request) {
                is EngineJsDialogRequest.Alert -> request.onConfirm()
                is EngineJsDialogRequest.Confirm -> request.onConfirm()
                is EngineJsDialogRequest.Prompt -> request.onConfirm(promptText)
            }
            onDismissed()
        }
    }

    val cancelDialog: () -> Unit = {
        if (!responded) {
            responded = true
            when (request) {
                is EngineJsDialogRequest.Alert -> request.onCancel()
                is EngineJsDialogRequest.Confirm -> request.onCancel()
                is EngineJsDialogRequest.Prompt -> request.onCancel()
            }
            onDismissed()
        }
    }

    DisposableEffect(request) {
        onDispose {
            if (!responded) {
                responded = true
                when (request) {
                    is EngineJsDialogRequest.Alert -> request.onCancel()
                    is EngineJsDialogRequest.Confirm -> request.onCancel()
                    is EngineJsDialogRequest.Prompt -> request.onCancel()
                }
            }
        }
    }

    val hostLabel = UrlUtils.extractHost(request.url).ifBlank { request.url }
    val title = when (request) {
        is EngineJsDialogRequest.Alert -> stringResource(R.string.js_dialog_alert_title)
        is EngineJsDialogRequest.Confirm -> stringResource(R.string.js_dialog_confirm_title)
        is EngineJsDialogRequest.Prompt -> stringResource(R.string.js_dialog_prompt_title)
    }
    val icon = when (request) {
        is EngineJsDialogRequest.Alert -> Icons.Outlined.Info
        is EngineJsDialogRequest.Confirm -> Icons.AutoMirrored.Outlined.HelpOutline
        is EngineJsDialogRequest.Prompt -> Icons.Outlined.Edit
    }

    OrbitDialog(
        onDismissRequest = cancelDialog,
        title = title,
        subtitle = hostLabel,
        icon = icon,
        actions = {
            if (request !is EngineJsDialogRequest.Alert) {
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
        if (request is EngineJsDialogRequest.Prompt) {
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
