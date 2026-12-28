package com.example.feature.browser.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.io.File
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
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingCallback by remember { mutableStateOf<((Array<Uri>?) -> Unit)?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var deferredCaptureRequest by remember { mutableStateOf<EngineFileChooserRequest?>(null) }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val callback = pendingCallback
        val captureFile = pendingCameraFile
        val captureUri = pendingCameraUri
        pendingCallback = null
        pendingCameraFile = null
        pendingCameraUri = null
        if (callback == null) {
            BrowserFileChooserHelper.deleteCaptureFile(captureFile)
            return@rememberLauncherForActivityResult
        }

        val uris = if (activityResult.resultCode == Activity.RESULT_OK) {
            BrowserFileChooserHelper.extractPickedUris(
                data = activityResult.data,
                cameraCaptureFile = captureFile,
                cameraCaptureUri = captureUri
            )
        } else {
            BrowserFileChooserHelper.deleteCaptureFile(captureFile)
            null
        }
        callback(uris)
    }

    val launchPlan: (EngineFileChooserRequest, Boolean) -> Boolean = remember(context, fileLauncher) {
        { request, hasCameraPermission ->
            val plan = BrowserFileChooserHelper.buildIntentPlan(
                context = context,
                request = request,
                hasCameraPermission = hasCameraPermission
            )
            pendingCameraFile = plan.cameraCaptureFile
            pendingCameraUri = plan.cameraCaptureUri

            val primaryIntent = plan.directCaptureIntent ?: plan.launchIntent
            val launched = runCatching {
                fileLauncher.launch(primaryIntent)
            }.isSuccess || (plan.directCaptureIntent != null && runCatching {
                fileLauncher.launch(plan.launchIntent)
            }.isSuccess) || runCatching {
                fileLauncher.launch(plan.fallbackIntent)
            }.isSuccess

            if (!launched) {
                BrowserFileChooserHelper.deleteCaptureFile(plan.cameraCaptureFile)
                pendingCameraFile = null
                pendingCameraUri = null
                pendingCallback = null
                request.onResult(null)
            }
            launched
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = deferredCaptureRequest
        deferredCaptureRequest = null
        if (request == null) return@rememberLauncherForActivityResult
        launchPlan(request, granted)
    }

    DisposableEffect(Unit) {
        onDispose {
            BrowserFileChooserHelper.deleteCaptureFile(pendingCameraFile)
            pendingCameraFile = null
            pendingCameraUri = null
            deferredCaptureRequest = null
            pendingCallback?.invoke(null)
            pendingCallback = null
        }
    }

    return remember(context, launchPlan, cameraPermissionLauncher) {
        { request ->
            BrowserFileChooserHelper.deleteCaptureFile(pendingCameraFile)
            pendingCameraFile = null
            pendingCameraUri = null
            deferredCaptureRequest = null
            pendingCallback?.invoke(null)
            pendingCallback = request.onResult

            val hasCameraPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasCameraPermission && BrowserFileChooserHelper.needsCameraPermission(request)) {
                deferredCaptureRequest = request
                val requested = runCatching {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }.isSuccess
                if (requested) {
                    true
                } else {
                    deferredCaptureRequest = null
                    launchPlan(request, false)
                }
            } else {
                launchPlan(request, hasCameraPermission)
            }
        }
    }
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
        val prevBehavior = controller?.systemBarsBehavior
        val prevLightStatus = controller?.isAppearanceLightStatusBars
        val prevLightNav = controller?.isAppearanceLightNavigationBars
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            if (controller != null) {
                prevBehavior?.let { controller.systemBarsBehavior = it }
                prevLightStatus?.let { controller.isAppearanceLightStatusBars = it }
                prevLightNav?.let { controller.isAppearanceLightNavigationBars = it }
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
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
