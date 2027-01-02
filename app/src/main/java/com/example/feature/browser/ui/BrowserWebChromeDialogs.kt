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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

internal data class PendingFileChooserSession(
    val callback: ((Array<Uri>?) -> Unit)? = null,
    val cameraFile: File? = null,
    val cameraUri: Uri? = null,
    val deferredCaptureRequest: EngineFileChooserRequest? = null
)

internal object EngineFileChooserPendingStore {
    private val sessions = mutableMapOf<String, PendingFileChooserSession>()

    fun get(key: String): PendingFileChooserSession? = sessions[key]

    fun put(key: String, session: PendingFileChooserSession) {
        sessions[key] = session
    }

    fun update(key: String, transform: (PendingFileChooserSession) -> PendingFileChooserSession) {
        val current = sessions[key] ?: PendingFileChooserSession()
        sessions[key] = transform(current)
    }

    fun consume(key: String): PendingFileChooserSession? = sessions.remove(key)

    /**
     * Cancels and cleans up a pending chooser session unless the host Activity is undergoing
     * a configuration change, keeping in-flight camera captures and callbacks alive.
     */
    fun onHostDisposed(
        key: String,
        isChangingConfigurations: Boolean,
        deleteCaptureFile: (File?) -> Unit
    ): Boolean {
        if (isChangingConfigurations) {
            return false
        }
        val discarded = sessions.remove(key) ?: return true
        deleteCaptureFile(discarded.cameraFile)
        discarded.callback?.invoke(null)
        return true
    }

    internal fun clearAllForTest() {
        sessions.clear()
    }
}

@Composable
internal fun rememberEngineFileChooserLauncher(): (EngineFileChooserRequest) -> Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val sessionKey = rememberSaveable { UUID.randomUUID().toString() }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val pending = EngineFileChooserPendingStore.consume(sessionKey)
        val callback = pending?.callback
        val captureFile = pending?.cameraFile
        val captureUri = pending?.cameraUri
        if (callback == null) {
            BrowserFileChooserHelper.deleteCaptureFileAsync(captureFile)
            return@rememberLauncherForActivityResult
        }

        if (activityResult.resultCode == Activity.RESULT_OK) {
            val resultData = activityResult.data
            coroutineScope.launch {
                val uris = withContext(Dispatchers.IO) {
                    BrowserFileChooserHelper.extractPickedUris(
                        data = resultData,
                        cameraCaptureFile = captureFile,
                        cameraCaptureUri = captureUri
                    )
                }
                callback(uris)
            }
        } else {
            BrowserFileChooserHelper.deleteCaptureFileAsync(captureFile)
            callback(null)
        }
    }

    val launchPlan: (EngineFileChooserRequest, Boolean) -> Boolean = remember(context, coroutineScope, fileLauncher, sessionKey) {
        { request, hasCameraPermission ->
            val expectedSession = EngineFileChooserPendingStore.get(sessionKey)
            coroutineScope.launch {
                val plan = withContext(Dispatchers.IO) {
                    BrowserFileChooserHelper.buildIntentPlan(
                        context = context,
                        request = request,
                        hasCameraPermission = hasCameraPermission
                    )
                }
                if (expectedSession == null || EngineFileChooserPendingStore.get(sessionKey) !== expectedSession) {
                    BrowserFileChooserHelper.deleteCaptureFileAsync(plan.cameraCaptureFile)
                    return@launch
                }
                EngineFileChooserPendingStore.update(sessionKey) { current ->
                    current.copy(
                        cameraFile = plan.cameraCaptureFile,
                        cameraUri = plan.cameraCaptureUri
                    )
                }

                val primaryIntent = plan.directCaptureIntent ?: plan.launchIntent
                val launched = runCatching {
                    fileLauncher.launch(primaryIntent)
                }.isSuccess || (plan.directCaptureIntent != null && runCatching {
                    fileLauncher.launch(plan.launchIntent)
                }.isSuccess) || runCatching {
                    fileLauncher.launch(plan.fallbackIntent)
                }.isSuccess

                if (!launched) {
                    EngineFileChooserPendingStore.consume(sessionKey)
                    BrowserFileChooserHelper.deleteCaptureFileAsync(plan.cameraCaptureFile)
                    request.onResult(null)
                }
            }
            true
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = EngineFileChooserPendingStore.get(sessionKey)?.deferredCaptureRequest
        EngineFileChooserPendingStore.update(sessionKey) { current ->
            current.copy(deferredCaptureRequest = null)
        }
        if (request == null) return@rememberLauncherForActivityResult
        launchPlan(request, granted)
    }

    DisposableEffect(sessionKey, context) {
        onDispose {
            val isChangingConfigurations = context.findActivity()?.isChangingConfigurations == true
            EngineFileChooserPendingStore.onHostDisposed(
                key = sessionKey,
                isChangingConfigurations = isChangingConfigurations,
                deleteCaptureFile = BrowserFileChooserHelper::deleteCaptureFileAsync
            )
        }
    }

    return remember(context, launchPlan, cameraPermissionLauncher, sessionKey) {
        { request ->
            EngineFileChooserPendingStore.onHostDisposed(
                key = sessionKey,
                isChangingConfigurations = false,
                deleteCaptureFile = BrowserFileChooserHelper::deleteCaptureFileAsync
            )
            EngineFileChooserPendingStore.put(
                key = sessionKey,
                session = PendingFileChooserSession(callback = request.onResult)
            )

            val hasCameraPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasCameraPermission && BrowserFileChooserHelper.needsCameraPermission(request)) {
                EngineFileChooserPendingStore.update(sessionKey) { current ->
                    current.copy(deferredCaptureRequest = request)
                }
                val requested = runCatching {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }.isSuccess
                if (requested) {
                    true
                } else {
                    EngineFileChooserPendingStore.update(sessionKey) { current ->
                        current.copy(deferredCaptureRequest = null)
                    }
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
